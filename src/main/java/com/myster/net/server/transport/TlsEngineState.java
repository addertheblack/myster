package com.myster.net.server.transport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;

/**
 * One connection's TLS record state. The drivers perform waits and delegated work outside
 * this monitor. Ciphertext stays in send order until the network driver accounts for it.
 */
final class TlsEngineState {
    /**
     * Result of one attempt to advance TLS, telling the driver what to do next.
     * An application read may need to send handshake data, and an application write may
     * need to receive it, so the driver must handle both network directions in either case.
     */
    enum Step {
        /** TLS consumed bytes, produced plaintext or advanced internal state/buffers; retry. */
        PROGRESS,

        /** More ciphertext is needed from the peer; read from the socket, then retry. */
        READ,

        /** Encrypted output is pending; write it to the socket, then retry. */
        WRITE,

        /** Run delegated TLS tasks, or wait for another caller already running them, then retry. */
        TASK,

        /** The write/handshake is complete with no pending output; the blocking driver returns 0. */
        IDLE,

        /** TLS input is closed; the blocking reader returns -1 after draining buffered plaintext. */
        EOF
    }

    private static final int MAX_BUFFER = 256 * 1024;
    private static final ByteBuffer EMPTY = ByteBuffer.allocate(0).asReadOnlyBuffer();

    private final SSLEngine engine;
    private ByteBuffer encryptedInput;
    private ByteBuffer encryptedOutput;
    private ByteBuffer plaintext;
    private long inputVersion;
    private boolean tasksRunning;
    private IOException taskFailure;

    TlsEngineState(SSLEngine engine) throws SSLException {
        this.engine = engine;
        int packetSize = engine.getSession().getPacketBufferSize();
        encryptedInput = allocate(packetSize);
        encryptedOutput = allocate(packetSize).flip();
        plaintext = allocate(engine.getSession().getApplicationBufferSize()).flip();
        engine.beginHandshake();
    }

    synchronized Step step(boolean wantsInput, ByteBuffer outgoing) throws IOException {
        if (taskFailure != null) {
            throw taskFailure;
        }
        if (tasksRunning) {
            return Step.TASK;
        }
        return switch (engine.getHandshakeStatus()) {
            case NEED_TASK -> Step.TASK;
            case NEED_WRAP -> wrap(EMPTY);
            case NEED_UNWRAP, NEED_UNWRAP_AGAIN -> encryptedOutput.hasRemaining()
                    ? Step.WRITE : unwrap();
            case NOT_HANDSHAKING, FINISHED -> {
                if (outgoing.hasRemaining()) {
                    if (engine.isOutboundDone()) {
                        throw new SSLException("TLS output is closed");
                    }
                    yield wrap(outgoing);
                }
                if (wantsInput) {
                    yield engine.isInboundDone() ? Step.EOF : unwrap();
                }
                yield encryptedOutput.hasRemaining() ? Step.WRITE : Step.IDLE;
            }
        };
    }

    private Step unwrap() throws SSLException {
        HandshakeStatus before = engine.getHandshakeStatus();
        encryptedInput.flip();
        plaintext.compact();
        SSLEngineResult result;
        try {
            result = engine.unwrap(encryptedInput, plaintext);
        } finally {
            plaintext.flip();
            encryptedInput.compact();
        }
        return switch (result.getStatus()) {
            // if we made no progress try reading more data. Maybe that will unjam us?
            case OK -> madeProgress(result, before) ? Step.PROGRESS : Step.READ;
            // badly named.
            // We need a complete record to decrypt, and we don't have one yet. Read more
            case BUFFER_UNDERFLOW -> {
                if (encryptedInput.capacity() < engine.getSession().getPacketBufferSize()
                        || !encryptedInput.hasRemaining()) {
                    encryptedInput = grow(encryptedInput.flip(), engine.getSession().getPacketBufferSize());
                }
                yield Step.READ;
            }
            // unwrap() Only consumes one record at a time so buffer overflow is all about sizing for a record
            case BUFFER_OVERFLOW -> {
                plaintext = grow(plaintext, engine.getSession().getApplicationBufferSize()).flip();
                yield Step.PROGRESS;
            }
            case CLOSED -> Step.PROGRESS;
        };
    }

    private static boolean madeProgress(SSLEngineResult result, HandshakeStatus previous) {
        return result.bytesConsumed() != 0 || result.bytesProduced() != 0
                || result.getHandshakeStatus() != previous;
    }

    /**
     * Processes outbound plaintext or TLS handshake/control work, retaining any produced
     * ciphertext in the output buffer.
     */
    private Step wrap(ByteBuffer outgoing) throws SSLException {
        if (encryptedOutput.hasRemaining()) {
            return Step.WRITE;
        }

        HandshakeStatus before = engine.getHandshakeStatus();
        encryptedOutput.clear();
        SSLEngineResult result;

        try {
            result = engine.wrap(outgoing, encryptedOutput);
        } finally {
            encryptedOutput.flip();
        }

        if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
            encryptedOutput = grow(encryptedOutput, engine.getSession().getPacketBufferSize()).flip();
            return Step.PROGRESS;
        }

        if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW
                || !madeProgress(result, before) && result.getStatus() != SSLEngineResult.Status.CLOSED) {
            throw new SSLException("TLS wrap could not make progress");
        }

        // step() also calls wrap(EMPTY) (madeProgress will return true) for NEED_WRAP during handshake/control work.
        // Although, this doens't happen with our current TLS configuration, we
        // should still handle the case where wrap() is called with no application data to send.
        return encryptedOutput.hasRemaining() ? Step.WRITE : Step.PROGRESS;
    }

    synchronized int plaintextAvailable() {
        return plaintext.remaining();
    }

    synchronized int readPlaintext(ByteBuffer destination) {
        int size = Math.min(plaintext.remaining(), destination.remaining());
        int limit = plaintext.limit();
        plaintext.limit(plaintext.position() + size);
        destination.put(plaintext);
        plaintext.limit(limit);
        return size;
    }

    synchronized int inputRoom() {
        return encryptedInput.remaining();
    }

//    synchronized boolean hasInput() {
//        return encryptedInput.position() != 0;
//    }

    synchronized long inputVersion() {
        return inputVersion;
    }

    synchronized void received(byte[] bytes, int size) {
        encryptedInput.put(bytes, 0, size);
        inputVersion++;
    }

    // Only the sole nonblocking driver uses these operations after blocking I/O has retired.
    // Only used by unit tests
    int readNetwork(SocketChannel channel, int budget) throws IOException {
        int limit = encryptedInput.limit();
        encryptedInput.limit(encryptedInput.position() + Math.min(budget, encryptedInput.remaining()));
        try {
            return channel.read(encryptedInput);
        } finally {
            encryptedInput.limit(limit);
        }
    }

    /** Copy what fits into the channel */
    int writeNetwork(SocketChannel channel, int budget) throws IOException {
        int limit = encryptedOutput.limit();
        encryptedOutput.limit(encryptedOutput.position() + Math.min(budget, encryptedOutput.remaining()));
        try {
            return channel.write(encryptedOutput);
        } finally {
            encryptedOutput.limit(limit);
        }
    }

    synchronized boolean hasOutput() {
        return encryptedOutput.hasRemaining();
    }

    synchronized ByteBuffer pendingOutput() {
        return encryptedOutput.duplicate();
    }

    synchronized void wrote(int size) {
        encryptedOutput.position(encryptedOutput.position() + size);
    }

    synchronized void networkEof() throws SSLException {
        inputVersion++;
        if (!engine.isInboundDone()) {
            engine.closeInbound();
        }
    }

    /** Claims all currently delegated tasks. A null result means another driver owns the batch. */
    synchronized List<Runnable> claimTasks() throws SSLException {
        if (tasksRunning) {
            return null;
        }
        List<Runnable> tasks = new ArrayList<>();
        for (Runnable task; (task = engine.getDelegatedTask()) != null; ) {
            tasks.add(task);
        }

        if (tasks.isEmpty() && engine.getHandshakeStatus() == HandshakeStatus.NEED_TASK) {
            throw new SSLException("TLS engine requested a task but supplied none");
        }

        tasksRunning = !tasks.isEmpty();

        return tasks;
    }

    synchronized void completeTasks(IOException failure) {
        taskFailure = failure;
        tasksRunning = false;
        notifyAll();
    }

    synchronized void awaitTasks() throws IOException {
        while (tasksRunning) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted waiting for TLS", e);
            }
        }
    }

    synchronized boolean beginClose() {
        if (tasksRunning || taskFailure != null) {
            return false;
        }

        engine.closeOutbound();

        return true;
    }

    private static ByteBuffer allocate(int size) throws SSLException {
        if (size > MAX_BUFFER) {
            throw new SSLException("TLS record buffer exceeds the transport limit");
        }

        return ByteBuffer.allocate(size);
    }

    /** Copies unread bytes and leaves the replacement in write mode. */
    private static ByteBuffer grow(ByteBuffer source, int required) throws SSLException {
        int size = Math.max(required, Math.min(MAX_BUFFER, source.capacity() * 2));

        if (size <= source.capacity()) {
            throw new SSLException("TLS record buffer cannot grow");
        }

        return allocate(size).put(source);
    }
}
