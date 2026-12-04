package com.myster.net.server.transport;

import java.io.BufferedOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.security.PublicKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;

import com.myster.bandwidth.ThrottledInputStream;
import com.myster.bandwidth.ThrottledOutputStream;
import com.myster.identity.Identity;
import com.myster.net.MysterSocket;
import com.myster.net.TlsContextUtils;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.net.stream.client.MysterDataOutputStream;

/**
 * Blocking server streams over a channel, with optional TLS and retained record state.
 * Output is buffered and flushed before input reads, TLS upgrades and nonblocking handoffs.
 * Closing either stream closes the blocking connection and unblocks its other users.
 * A transport driver in this package can switch an idle connection to nonblocking mode.
 * That retires stream I/O while preserving the channel, peer identity and TLS buffers.
 * Closing the socket or either stream closes the connection in either mode.
 * Flush final application output explicitly before closing.
 */
public final class ChannelMysterSocket extends MysterSocket {
    private final Transport transport;

    public ChannelMysterSocket(Socket socket) throws IOException {
        this(new Transport(socket));
    }

    private ChannelMysterSocket(Transport transport) {
        super(new MysterDataInputStream(transport.input()) {
            @Override
            public void close() throws IOException {
                transport.close();
            }
        }, new MysterDataOutputStream(transport.output) {
            @Override
            public void close() throws IOException {
                transport.close();
            }
        });
        this.transport = transport;
    }

    /** Flushes plaintext output, including STLS acceptance, then performs the server handshake. */
    public void startTls(Identity identity) throws IOException {
        transport.startTls(identity);
    }

    public boolean isEncrypted() {
        return transport.tls != null;
    }

    @Override
    public Optional<PublicKey> getAuthenticatedPeerKey() {
        return transport.peerKey;
    }

    /** Package protected for unit tests */
    Transport transport() {
        return transport;
    }

    @Override
    public InetAddress getInetAddress() {
        return transport.socket.getInetAddress();
    }

    @Override
    public InetAddress getLocalAddress() {
        return transport.socket.getLocalAddress();
    }

    @Override
    public int getPort() {
        return transport.socket.getPort();
    }

    @Override
    public int getLocalPort() {
        return transport.socket.getLocalPort();
    }

    @Override
    public MysterDataInputStream getInputStream() {
        return in;
    }

    @Override
    public MysterDataOutputStream getOutputStream() {
        return out;
    }

    @Override
    public void setSoLinger(boolean on, int value) throws SocketException {
        transport.socket.setSoLinger(on, value);
    }

    @Override
    public int getSoLinger() throws SocketException {
        return transport.socket.getSoLinger();
    }

    @Override
    public void setSoTimeout(int timeout) throws SocketException {
        transport.socket.setSoTimeout(timeout);
    }

    @Override
    public int getSoTimeout() throws SocketException {
        return transport.socket.getSoTimeout();
    }

    /** Closes the connection and unblocks network users in either mode. */
    @Override
    public void close() throws IOException {
        transport.close();
    }

    @Override
    public String toString() {
        return transport.socket.toString();
    }

    /** Package protected for unit tests */
    static final class Transport {
        private static final ByteBuffer EMPTY = ByteBuffer.allocate(0).asReadOnlyBuffer();

        private enum Owner { BLOCKING, NONBLOCKING, CLOSED }

        /** Package protected for unit tests */
        final SocketChannel channel;
        private final Socket socket;
        private final InputStream rawInput;
        private final OutputStream rawOutput;
        private final OutputStream output;
        private final Object networkReader = new Object();
        private final Object networkWriter = new Object();
        private final Object appReader = new Object();
        private final Object appWriter = new Object();
        private final byte[] encryptedRead = new byte[16 * 1024];

        private Owner owner = Owner.BLOCKING;
        private int operations;
        private boolean upgrading;
        /** Package protected for unit tests */
        TlsEngineState tls;
        private Optional<PublicKey> peerKey = Optional.empty();

        private Transport(Socket socket) throws IOException {
            this.socket = socket;
            channel = socket.getChannel();
            if (channel == null || !channel.isBlocking() || !channel.isConnected()) {
                throw new IOException("Server streams require a connected blocking SocketChannel");
            }
            rawInput = socket.getInputStream();
            rawOutput = socket.getOutputStream();
            output = createOutput();
        }

        private synchronized void beginBlocking() throws IOException {
            if (owner != Owner.BLOCKING || !channel.isOpen() || upgrading) {
                throw new IOException("Blocking streams are closed");
            }
            operations++;
        }

        private synchronized void endBlocking() {
            operations--;
        }

        private void startTls(Identity identity) throws IOException {
            synchronized (appWriter) {
                output.flush();
                synchronized (this) {
                    if (tls != null || operations != 0) {
                        throw new IOException("TLS requires an idle plaintext connection");
                    }
                    beginBlocking();
                    upgrading = true;
                }
            }

            try {
                var engine = TlsContextUtils.create(identity, Optional.empty()).createSSLEngine();

                engine.setUseClientMode(false);
                engine.setWantClientAuth(true);

                tls = new TlsEngineState(engine);

                // Small TLS writes often form one request or acknowledgement. Avoid waiting
                // for TCP's delayed acknowledgement between consecutive records.
                socket.setTcpNoDelay(true);

                driveBlocking(false, EMPTY, EMPTY);


                try {
                    peerKey = Optional.of(engine.getSession().getPeerCertificates()[0].getPublicKey());
                } catch (SSLPeerUnverifiedException anonymous) {
                    peerKey = Optional.empty();
                }
            } finally {
                synchronized (this) {
                    upgrading = false;
                    endBlocking();
                }
            }
        }

        /**
         * Adapts the TLS engine's incremental processing to blocking stream I/O. Used for
         * application reads and writes, and for the initial handshake with both buffers empty.
         * Either operation may require network reads, writes or delegated TLS tasks, so this
         * loop handles all three until the requested operation can return.
         *
         * <p>Each TLS step wraps source plaintext, unwraps buffered ciphertext, or reports the
         * work it needs next. The helpers satisfy that request using blocking socket streams
         * (preserving SO_TIMEOUT), or run/wait for delegated tasks, then the loop tries again.
         * Network waits occur outside the TLS state monitor so a concurrent reader and writer
         * can both make progress. The input version lets readEncrypted skip a redundant read
         * if the other caller has already supplied ciphertext since this step began.
         *
         * <p>A read returns as soon as any plaintext is available, without waiting to fill
         * destination.
         * A write consumes the entire source and drains pending ciphertext before reaching
         * IDLE; passing an empty source for a write drives only the handshake and pending TLS
         * output. Partial TLS records and unused plaintext remain in tls for subsequent calls.
         *
         * @param reading true to obtain plaintext; false to finish a write or handshake
         * @param source plaintext to send; its position advances as TLS consumes it
         * @param destination receives plaintext when reading; its position advances accordingly
         * @return plaintext bytes read, -1 at TLS input EOF, or 0 when a write/handshake is idle
         * @throws IOException if network I/O or TLS processing fails, or the channel is closed
         */
        private int driveBlocking(boolean reading, ByteBuffer source, ByteBuffer destination)
                throws IOException {
            while (channel.isOpen()) {
                if (reading && tls.plaintextAvailable() > 0) {
                    return tls.readPlaintext(destination);
                }
                long inputVersion = tls.inputVersion();
                switch (tls.step(reading, source)) {
                    case READ -> readEncrypted(inputVersion);
                    case WRITE -> writeEncrypted();
                    case TASK -> runTasks();
                    case PROGRESS -> { }
                    case IDLE -> {
                        return 0;
                    }
                    case EOF -> {
                        return -1;
                    }
                }
            }
            throw new IOException("TLS channel is closed");
        }

        private void readEncrypted(long version) throws IOException {
            synchronized (networkReader) {
                if (version != tls.inputVersion()) {
                    return;
                }
                // Socket-view reads retain SO_TIMEOUT. Raw channel reads do not honor it.
                int room = Math.min(tls.inputRoom(), encryptedRead.length);
                int count = rawInput.read(encryptedRead, 0, room);
                if (count < 0) {
                    tls.networkEof();
                } else {
                    tls.received(encryptedRead, count);
                }
            }
        }

        private void writeEncrypted() throws IOException {
            synchronized (networkWriter) {
                ByteBuffer output = tls.pendingOutput();
                int size = output.remaining();
                if (size > 0) {
                    rawOutput.write(output.array(), output.arrayOffset() + output.position(), size);
                    tls.wrote(size);
                }
            }
        }

        private void runTasks() throws IOException {
            List<Runnable> tasks = tls.claimTasks();
            if (tasks == null) {
                tls.awaitTasks();
                return;
            }
            if (tasks.isEmpty()) {
                return;
            }
            IOException failure = null;
            try {
                tasks.forEach(Runnable::run);
            } catch (RuntimeException e) {
                failure = new SSLException("TLS delegated task failed", e);
                throw e;
            } finally {
                tls.completeTasks(failure);
            }
        }

        private InputStream input() {
            var plain = new InputStream() {
                @Override
                public int read() throws IOException {
                    byte[] value = new byte[1];
                    return read(value, 0, 1) < 0 ? -1 : Byte.toUnsignedInt(value[0]);
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    Objects.checkFromIndexSize(offset, length, bytes.length);
                    if (length == 0) {
                        return 0;
                    }
                    return tls == null ? rawInput.read(bytes, offset, length)
                            : driveBlocking(true, EMPTY, ByteBuffer.wrap(bytes, offset, length));
                }

                @Override
                public int available() throws IOException {
                    return tls == null ? rawInput.available() : tls.plaintextAvailable();
                }
            };

            return new FilterInputStream(new ThrottledInputStream(plain)) {
                @Override
                public int read() throws IOException {
                    synchronized (appReader) {
                        beginBlocking();
                        try {
                            output.flush();
                            return in.read();
                        } finally {
                            endBlocking();
                        }
                    }
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    synchronized (appReader) {
                        beginBlocking();
                        try {
                            output.flush();
                            return in.read(bytes, offset, length);
                        } finally {
                            endBlocking();
                        }
                    }
                }

                @Override
                public long skip(long length) throws IOException {
                    synchronized (appReader) {
                        beginBlocking();
                        try {
                            output.flush();
                            return in.skip(length);
                        } finally {
                            endBlocking();
                        }
                    }
                }

                @Override
                public int available() throws IOException {
                    beginBlocking();
                    try {
                        return in.available();
                    } finally {
                        endBlocking();
                    }
                }
            };
        }

        private OutputStream createOutput() {
            var plain = new OutputStream() {
                @Override
                public void write(int value) throws IOException {
                    write(new byte[] { (byte) value }, 0, 1);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    Objects.checkFromIndexSize(offset, length, bytes.length);
                    if (tls == null) {
                        rawOutput.write(bytes, offset, length);
                    } else {
                        driveBlocking(false, ByteBuffer.wrap(bytes, offset, length), EMPTY);
                    }
                }

                @Override
                public void flush() throws IOException {
                    rawOutput.flush();
                }
            };
            // Keep ownership checks outside the buffer so retired streams reject even small writes.
            return new FilterOutputStream(new BufferedOutputStream(new ThrottledOutputStream(plain))) {
                @Override
                public void write(int value) throws IOException {
                    synchronized (appWriter) {
                        beginBlocking();
                        try {
                            out.write(value);
                        } finally {
                            endBlocking();
                        }
                    }
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    synchronized (appWriter) {
                        beginBlocking();
                        try {
                            out.write(bytes, offset, length);
                        } finally {
                            endBlocking();
                        }
                    }
                }

                @Override
                public void flush() throws IOException {
                    synchronized (appWriter) {
                        beginBlocking();
                        try {
                            out.flush();
                        } finally {
                            endBlocking();
                        }
                    }
                }
            };
        }

        /**
         * Flushes buffered output and retires blocking streams without replacing TLS state.
         * The caller becomes the sole
         * driver of the channel and TLS buffers; no selector, worker or callback is started.
         * Active stream operations, including negotiation and bandwidth waits, refuse the switch.
         * Package protected for unit tests.
         */
        void switchToNonBlocking() throws IOException {
            checkNonBlockingHandoff();
            synchronized (appWriter) {
                output.flush();
                synchronized (this) {
                    checkNonBlockingHandoff();
                    channel.configureBlocking(false);
                    owner = Owner.NONBLOCKING;
                }
            }
        }

        private synchronized void checkNonBlockingHandoff() throws IOException {
            if (owner != Owner.BLOCKING || operations != 0 || !channel.isOpen()) {
                throw new IOException("Connection is not ready for nonblocking I/O");
            }
        }

        private void close() throws IOException {
            boolean quiescent;
            synchronized (this) {
                if (owner == Owner.CLOSED) {
                    return;
                }
                quiescent = owner == Owner.BLOCKING && operations == 0;
                owner = Owner.CLOSED;
            }
            try {
                if (quiescent && tls != null && channel.isOpen()) {
                    channel.configureBlocking(false);
                    sendCloseAlert();
                }
            } finally {
                channel.close();
            }
        }

        /** Best effort with a fixed work bound. A slow peer cannot delay final close. */
        private void sendCloseAlert() throws IOException {
            if (!tls.beginClose()) {
                return;
            }
            for (int i = 0; i < 8; i++) {
                switch (tls.step(false, EMPTY)) {
                    case WRITE -> {
                        if (tls.writeNetwork(channel, Integer.MAX_VALUE) == 0) {
                            return;
                        }
                    }
                    case PROGRESS -> { }
                    default -> {
                        return;
                    }
                }
            }
        }
    }
}
