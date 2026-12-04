package com.myster.net.server.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;

import com.myster.identity.Identity;
import com.myster.net.MysterAddress;
import com.myster.net.TLSSocket;

class TestChannelMysterSocket {
    @TempDir
    Path directory;

    @Test
    @Timeout(10)
    void smallWritesStayBufferedUntilExplicitFlush() throws Exception {
        try (var listener = ServerSocketChannel.open()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            try (var client = SocketChannel.open(listener.getLocalAddress());
                 var socket = new ChannelMysterSocket(listener.accept().socket())) {
                client.socket().setSoTimeout(100);
                var input = new DataInputStream(client.socket().getInputStream());
                socket.out.write(42);
                socket.out.writeInt(12345);
                assertThrows(SocketTimeoutException.class, input::read);

                socket.out.flush();
                client.socket().setSoTimeout(3000);
                assertEquals(42, input.readUnsignedByte());
                assertEquals(12345, input.readInt());
            }
        }
    }

    @Test
    @Timeout(10)
    void aFlushFailurePreventsTheInputRead() throws Exception {
        var failure = new IOException("Cannot send buffered output");
        var input = mock(InputStream.class);
        var output = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw failure;
            }
        };
        try (var listener = ServerSocketChannel.open()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            try (var client = SocketChannel.open(listener.getLocalAddress());
                 var channel = listener.accept()) {
                var socketView = mock(Socket.class);
                when(socketView.getChannel()).thenReturn(channel);
                when(socketView.getInputStream()).thenReturn(input);
                when(socketView.getOutputStream()).thenReturn(output);
                try (var socket = new ChannelMysterSocket(socketView)) {
                    socket.out.write(42);
                    assertSame(failure, assertThrows(IOException.class, socket.in::read));
                    verifyNoInteractions(input);
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"false, single", "false, array", "false, slice", "false, fully", "false, int",
                "true, single", "true, array", "true, slice", "true, fully", "true, int"})
    @Timeout(10)
    void inputReadsFlushBufferedOutputBeforeWaitingForTheReply(boolean encrypted, String readMethod)
            throws Exception {
        var identity = new Identity("flush-server", directory.toFile());
        byte[] reply = {42, 42, 42, 42};
        try (var listener = ServerSocketChannel.open();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            var address = (InetSocketAddress) listener.getLocalAddress();
            var server = workers.submit(() -> {
                try (var socket = new ChannelMysterSocket(listener.accept().socket())) {
                    socket.setSoTimeout(3000);
                    if (encrypted) {
                        assertEquals(TLSSocket.STLS_CONNECTION_SECTION, socket.in.readInt());
                        socket.out.write(1);
                        socket.startTls(identity);
                    }
                    socket.out.writeInt(12345);
                    switch (readMethod) {
                        case "single" -> assertEquals(42, socket.in.read());
                        case "array" -> {
                            byte[] received = new byte[1];
                            assertEquals(1, socket.in.read(received));
                            assertEquals(42, received[0]);
                        }
                        case "slice" -> {
                            byte[] received = new byte[3];
                            assertEquals(1, socket.in.read(received, 1, 1));
                            assertArrayEquals(new byte[] {0, 42, 0}, received);
                        }
                        case "fully" -> {
                            byte[] received = new byte[reply.length];
                            socket.in.readFully(received);
                            assertArrayEquals(reply, received);
                        }
                        case "int" -> assertEquals(0x2a2a2a2a, socket.in.readInt());
                        default -> throw new AssertionError("Unknown read method: " + readMethod);
                    }
                }
                return null;
            });
            try (var client = encrypted ? TLSSocket.createClientSocket(
                         new MysterAddress(address.getAddress(), address.getPort()), identity, Optional.empty())
                         : new ChannelMysterSocket(SocketChannel.open(address).socket())) {
                client.setSoTimeout(3000);
                assertEquals(12345, client.in.readInt());
                client.out.write(reply);
                client.out.flush();
            }
            server.get(3, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(10)
    void modeSwitchPreservesPipelinedBytesAndIdentityWithoutAnAsyncService(boolean encrypted) throws Exception {
        var identity = new Identity("switch", directory.toFile());
        byte[] payload = ByteBuffer.allocate(23).putInt(3).put(new byte[] {1, 2, 3})
                .putInt(0).putInt(8).putLong(128).array();
        try (var listener = ServerSocketChannel.open();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            var address = (InetSocketAddress) listener.getLocalAddress();
            var server = workers.submit(() -> {
                try (var socket = new ChannelMysterSocket(listener.accept().socket())) {
                    socket.setSoTimeout(3000);
                    if (encrypted) {
                        assertEquals(TLSSocket.STLS_CONNECTION_SECTION, socket.in.readInt());
                        socket.out.write(1);
                        socket.out.flush();
                        socket.startTls(identity);
                    }
                    assertEquals(999_010, socket.in.readInt());
                    var transport = socket.transport();
                    var channel = transport.channel;
                    var tls = transport.tls;
                    var peer = socket.getAuthenticatedPeerKey();
                    assertEquals(encrypted ? identity.getMainIdentity().map(key -> key.getPublic())
                            : Optional.empty(), peer);
                    if (encrypted) {
                        assertEquals(payload.length, tls.plaintextAvailable());
                    }
                    socket.out.write(42);
                    transport.switchToNonBlocking();
                    assertFalse(channel.isBlocking());
                    assertEquals(channel, transport.channel);
                    assertEquals(tls, transport.tls);
                    assertEquals(peer, socket.getAuthenticatedPeerKey());
                    assertThrows(IOException.class, socket.in::read);
                    assertThrows(IOException.class, () -> socket.out.write(1));
                    assertThrows(IOException.class, transport::switchToNonBlocking);
                    ByteBuffer received = ByteBuffer.allocate(payload.length);
                    exchangeNonBlocking(transport, received, ByteBuffer.wrap(payload));
                    assertArrayEquals(payload, received.array());
                    socket.close();
                    assertFalse(channel.isOpen());
                }
                return null;
            });
            try (var client = encrypted ? TLSSocket.createClientSocket(
                         new MysterAddress(address.getAddress(), address.getPort()), identity, Optional.empty())
                         : new ChannelMysterSocket(SocketChannel.open(address).socket())) {
                client.setSoTimeout(3000);
                client.out.write(ByteBuffer.allocate(4 + payload.length).putInt(999_010).put(payload).array());
                client.out.flush();
                assertEquals(42, client.in.readUnsignedByte());
                byte[] response = new byte[payload.length];
                client.in.readFully(response);
                assertArrayEquals(payload, response);
            }
            server.get(3, TimeUnit.SECONDS);
        }
    }

    private static void exchangeNonBlocking(ChannelMysterSocket.Transport transport,
                                            ByteBuffer received, ByteBuffer outgoing) throws Exception {
        try (var selector = Selector.open()) {
            var key = transport.channel.register(selector, 0);
            for (int i = 0; i < 1000; i++) {
                var tls = transport.tls;
                if (!received.hasRemaining() && !outgoing.hasRemaining() && (tls == null || !tls.hasOutput())) {
                    return;
                }
                if (tls == null) {
                    int interest = transport.channel.write(outgoing) == 0 && outgoing.hasRemaining()
                            ? SelectionKey.OP_WRITE : 0;
                    if (received.hasRemaining()) {
                        int count = transport.channel.read(received);
                        if (count < 0) {
                            throw new EOFException();
                        }
                        if (count == 0) {
                            interest |= SelectionKey.OP_READ;
                        }
                    }
                    if (interest != 0) {
                        key.interestOps(interest);
                        selector.select(1000);
                        selector.selectedKeys().clear();
                    }
                    continue;
                }
                tls.readPlaintext(received);
                if (!received.hasRemaining() && !outgoing.hasRemaining() && !tls.hasOutput()) {
                    return;
                }
                boolean progressed = false;
                int interest = switch (tls.step(true, outgoing)) {
                    case READ -> {
                        int count = tls.readNetwork(transport.channel, 64 * 1024);
                        if (count < 0) {
                            tls.networkEof();
                        }
                        progressed = count > 0;
                        yield count == 0 ? SelectionKey.OP_READ : 0;
                    }
                    case WRITE -> 0;
                    case TASK -> {
                        tls.claimTasks().forEach(Runnable::run);
                        tls.completeTasks(null);
                        progressed = true;
                        yield 0;
                    }
                    case EOF -> throw new EOFException();
                    case PROGRESS -> {
                        progressed = true;
                        yield 0;
                    }
                    default -> 0;
                };
                if (tls.hasOutput()) {
                    progressed |= tls.writeNetwork(transport.channel, 64 * 1024) > 0;
                    if (tls.hasOutput()) {
                        interest |= SelectionKey.OP_WRITE;
                    }
                }
                if (!progressed && interest != 0) {
                    key.interestOps(interest);
                    selector.select(1000);
                    selector.selectedKeys().clear();
                }
            }
            throw new AssertionError("Nonblocking transport failed to make progress");
        }
    }

    @Test
    @Timeout(10)
    void modeSwitchRefusesAnActiveBlockingReadAndLeavesItUsable() throws Exception {
        var entered = new CountDownLatch(1);
        try (var listener = ServerSocketChannel.open();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            try (var client = SocketChannel.open(listener.getLocalAddress());
                 var channel = listener.accept()) {
                var socketView = mock(Socket.class);
                when(socketView.getChannel()).thenReturn(channel);
                when(socketView.getInputStream()).thenReturn(new FilterInputStream(channel.socket().getInputStream()) {
                    @Override
                    public int read(byte[] bytes, int offset, int length) throws IOException {
                        entered.countDown();
                        return super.read(bytes, offset, length);
                    }
                });
                when(socketView.getOutputStream()).thenReturn(channel.socket().getOutputStream());
                try (var socket = new ChannelMysterSocket(socketView)) {
                    var reader = workers.submit(() -> socket.in.readUnsignedByte());
                    assertTrue(entered.await(3, TimeUnit.SECONDS));
                    assertThrows(IOException.class, socket.transport()::switchToNonBlocking);
                    assertTrue(channel.isBlocking());
                    client.write(ByteBuffer.wrap(new byte[] {42}));
                    assertEquals(42, reader.get(3, TimeUnit.SECONDS));
                    socket.transport().switchToNonBlocking();
                    assertFalse(channel.isBlocking());
                }
                assertFalse(channel.isOpen());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    @Timeout(10)
    void closingEitherStreamClosesTheChannelAndUnblocksReads(boolean encrypted, boolean closeOutput)
            throws Exception {
        var identity = new Identity("close-server", directory.toFile());
        try (var listener = ServerSocketChannel.open();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            var accepted = workers.submit(() -> {
                var transport = new ChannelMysterSocket(listener.accept().socket());
                if (encrypted) {
                    assertEquals(TLSSocket.STLS_CONNECTION_SECTION, transport.in.readInt());
                    transport.out.write(1);
                    transport.startTls(identity);
                }
                return transport;
            });
            var address = (InetSocketAddress) listener.getLocalAddress();
            try (AutoCloseable client = encrypted
                    ? TLSSocket.createClientSocket(new MysterAddress(address.getAddress(), address.getPort()),
                            identity, Optional.empty())
                    : new Socket(address.getAddress(), address.getPort());
                 var transport = accepted.get(3, TimeUnit.SECONDS)) {
                var reading = new CountDownLatch(1);
                var reader = workers.submit(() -> {
                    reading.countDown();
                    assertThrows(IOException.class, transport.in::read);
                });
                reading.await();
                if (closeOutput) {
                    transport.out.close();
                } else {
                    transport.in.close();
                }
                assertFalse(transport.transport().channel.isOpen());
                assertThrows(IOException.class, () -> transport.out.write(1));
                assertThrows(IOException.class, transport.out::flush);
                reader.get(3, TimeUnit.SECONDS);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(15)
    void existingClientAuthenticatesAndTransfersBinaryData(boolean useEngine) throws Exception {
        var serverIdentity = new Identity("server", directory.toFile());
        var clientIdentity = new Identity("client", directory.toFile());
        var serverKey = serverIdentity.getMainIdentity().orElseThrow().getPublic();
        var clientKey = clientIdentity.getMainIdentity().orElseThrow().getPublic();
        byte[] bytes = new byte[256 * 1024];
        new Random(1).nextBytes(bytes);
        var timedOut = new CountDownLatch(1);

        try (var listener = ServerSocketChannel.open();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            var address = (InetSocketAddress) listener.getLocalAddress();
            var server = workers.submit(() -> {
                try (var channel = listener.accept()) {
                    var socket = channel.socket();
                    socket.setSoTimeout(2000);
                    assertEquals(TLSSocket.STLS_CONNECTION_SECTION,
                            new DataInputStream(socket.getInputStream()).readInt());
                    socket.getOutputStream().write(1);
                    try (var transport = useEngine ? new ChannelMysterSocket(socket)
                            : TLSSocket.upgradeServerSocket(socket, serverIdentity)) {
                        if (transport instanceof ChannelMysterSocket engineSocket) {
                            engineSocket.startTls(serverIdentity);
                        }
                        assertEquals(Optional.of(clientKey), transport.getAuthenticatedPeerKey());
                        CountDownLatch reading = new CountDownLatch(1);
                        var reply = workers.submit(() -> {
                            reading.countDown();
                            return transport.in.readUnsignedByte();
                        });
                        reading.await();
                        long start = System.nanoTime();
                        transport.out.write(bytes, 0, 1);
                        transport.out.write(bytes, 1, bytes.length - 1);
                        transport.out.flush();
                        assertEquals(42, reply.get(3, TimeUnit.SECONDS));
                        System.out.printf("Loopback TLS %s 256 KiB exchange: %.2f ms%n",
                                useEngine ? "engine" : "socket", (System.nanoTime() - start) / 1_000_000.0);
                        if (useEngine) {
                            transport.setSoTimeout(75);
                            assertThrows(SocketTimeoutException.class, transport.in::read);
                            transport.setSoTimeout(0);
                            timedOut.countDown();
                            assertEquals(43, transport.in.readUnsignedByte());
                        }
                    }
                }
                return null;
            });
            try (var client = TLSSocket.createClientSocket(
                    new MysterAddress(address.getAddress(), address.getPort()),
                    clientIdentity, Optional.of(serverKey))) {
                client.setSoTimeout(2000);
                byte[] received = new byte[bytes.length];
                client.in.readFully(received);
                assertArrayEquals(bytes, received);
                client.out.write(42);
                client.out.flush();
                if (useEngine) {
                    org.junit.jupiter.api.Assertions.assertTrue(timedOut.await(2, TimeUnit.SECONDS));
                    client.out.write(43);
                }
            }
            server.get(3, TimeUnit.SECONDS);
        }
    }
}
