package com.myster.net.server.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLEngineResult.Status;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.myster.identity.Identity;
import com.myster.net.TlsContextUtils;

@Timeout(10)
class TestTlsEngineState {
    private static final ByteBuffer EMPTY = ByteBuffer.allocate(0).asReadOnlyBuffer();

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(ints = {1, 65536})
    void realEnginesRetainFragmentedAndCoalescedRecordsAndCloseAlerts(int fragment) throws Exception {
        var identity = new Identity("engine", directory.toFile());
        var clientEngine = TlsContextUtils.create(identity, Optional.empty()).createSSLEngine();
        clientEngine.setUseClientMode(true);
        var serverEngine = TlsContextUtils.create(identity, Optional.empty()).createSSLEngine();
        serverEngine.setUseClientMode(false);
        serverEngine.setWantClientAuth(true);
        var client = new TlsEngineState(clientEngine);
        var server = new TlsEngineState(serverEngine);
        byte[] expected = new byte[48 * 1024];
        new Random(5).nextBytes(expected);
        ByteBuffer outgoing = ByteBuffer.wrap(expected);
        ByteBuffer incoming = ByteBuffer.allocate(expected.length);
        for (int i = 0; incoming.hasRemaining() && i < 200_000; i++) {
            advance(client, server, outgoing, fragment);
            advance(server, client, EMPTY, fragment);
            server.readPlaintext(incoming);
        }
        assertFalse(incoming.hasRemaining(), "TLS stalled before delivering the complete payload");
        assertArrayEquals(expected, incoming.array());
        assertEquals(identity.getMainIdentity().orElseThrow().getPublic(),
                serverEngine.getSession().getPeerCertificates()[0].getPublicKey());
        assertTrue(client.beginClose());
        boolean eof = false;
        for (int i = 0; !eof && i < 100_000; i++) {
            advance(client, server, EMPTY, fragment);
            eof = advance(server, client, EMPTY, fragment) == TlsEngineState.Step.EOF;
        }
        assertTrue(eof, "close_notify must produce orderly EOF");
        server.networkEof();
    }

    private static TlsEngineState.Step advance(TlsEngineState from, TlsEngineState to,
                                               ByteBuffer bytes, int fragment) throws Exception {
        var next = from.step(true, bytes);
        if (next == TlsEngineState.Step.TASK) {
            var tasks = from.claimTasks();
            assertTrue(tasks != null && !tasks.isEmpty());
            tasks.forEach(Runnable::run);
            from.completeTasks(null);
        }
        if (from.hasOutput()) {
            ByteBuffer pending = from.pendingOutput();
            int count = Math.min(fragment, Math.min(pending.remaining(), to.inputRoom()));
            byte[] part = new byte[count];
            pending.get(part);
            to.received(part, count);
            from.wrote(count);
        }
        return next;
    }

    @Test
    void shortAndZeroWritesPreservePendingRecordAndApplicationOrder() throws Exception {
        var engine = engine(16);
        when(engine.wrap(any(ByteBuffer.class), any(ByteBuffer.class))).thenAnswer(call -> {
            ByteBuffer source = call.getArgument(0);
            ByteBuffer target = call.getArgument(1);
            int size = source.remaining();
            target.put(source);
            return new SSLEngineResult(Status.OK, HandshakeStatus.NOT_HANDSHAKING, size, size);
        });
        var state = new TlsEngineState(engine);
        assertEquals(TlsEngineState.Step.WRITE, state.step(false, ByteBuffer.wrap(new byte[] {1, 2, 3, 4})));
        var second = ByteBuffer.wrap(new byte[] {5, 6});
        assertEquals(TlsEngineState.Step.WRITE, state.step(false, second));
        assertEquals(0, second.position());
        var wire = new ByteArrayOutputStream();
        var channel = mock(SocketChannel.class);
        when(channel.write(any(ByteBuffer.class))).thenReturn(0);
        assertEquals(0, state.writeNetwork(channel, 16));
        assertEquals(4, state.pendingOutput().remaining());
        when(channel.write(any(ByteBuffer.class))).thenAnswer(call -> {
            ByteBuffer source = call.getArgument(0);
            int count = Math.min(2, source.remaining());
            for (int i = 0; i < count; i++) {
                wire.write(source.get());
            }
            return count;
        });
        assertEquals(1, state.writeNetwork(channel, 1));
        assertEquals(2, state.writeNetwork(channel, 16));
        assertEquals(1, state.writeNetwork(channel, 16));
        assertFalse(state.hasOutput());
        assertEquals(TlsEngineState.Step.WRITE, state.step(false, second));
        assertEquals(2, state.writeNetwork(channel, 16));
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6}, wire.toByteArray());
    }

    @Test
    void delegatedTasksHaveOneOwnerAndPreserveTheirFailure() throws Exception {
        var engine = engine(16);
        when(engine.getHandshakeStatus()).thenReturn(HandshakeStatus.NEED_TASK);
        when(engine.getDelegatedTask()).thenReturn(() -> { }, null);
        var state = new TlsEngineState(engine);
        assertEquals(TlsEngineState.Step.TASK, state.step(false, EMPTY));
        assertEquals(1, state.claimTasks().size());
        assertEquals(null, state.claimTasks());
        assertEquals(TlsEngineState.Step.TASK, state.step(false, EMPTY));
        var failure = new SSLException("Test delegated task failure");
        state.completeTasks(failure);
        assertSame(failure, assertThrows(SSLException.class, () -> state.step(false, EMPTY)));
    }

    @Test
    void unwrapAgainCanProgressWithoutNewNetworkInput() throws Exception {
        var engine = engine(16);
        var status = new AtomicReference<>(HandshakeStatus.NEED_UNWRAP_AGAIN);
        when(engine.getHandshakeStatus()).thenAnswer(call -> status.get());
        when(engine.unwrap(any(ByteBuffer.class), any(ByteBuffer.class))).thenAnswer(call -> {
            status.set(HandshakeStatus.NOT_HANDSHAKING);
            return new SSLEngineResult(Status.OK, HandshakeStatus.FINISHED, 0, 0);
        });
        var state = new TlsEngineState(engine);
        assertEquals(TlsEngineState.Step.PROGRESS, state.step(false, EMPTY));
        assertEquals(TlsEngineState.Step.IDLE, state.step(false, EMPTY));
    }

    @Test
    void overflowGrowthIsBoundedAndTruncatedTlsReportsFailure() throws Exception {
        var engine = engine(16);
        when(engine.wrap(any(ByteBuffer.class), any(ByteBuffer.class))).thenReturn(
                new SSLEngineResult(Status.BUFFER_OVERFLOW, HandshakeStatus.NOT_HANDSHAKING, 0, 0));
        var state = new TlsEngineState(engine);
        assertThrows(SSLException.class, () -> {
            for (int i = 0; i < 30; i++) {
                state.step(false, ByteBuffer.wrap(new byte[] {1}));
            }
        });
        var identity = new Identity("truncated", directory.toFile());
        var real = TlsContextUtils.create(identity, Optional.empty()).createSSLEngine();
        real.setUseClientMode(false);
        assertThrows(SSLException.class, new TlsEngineState(real)::networkEof);
    }

    private static SSLEngine engine(int bufferSize) {
        var engine = mock(SSLEngine.class);
        var session = mock(SSLSession.class);
        when(engine.getSession()).thenReturn(session);
        when(session.getPacketBufferSize()).thenReturn(bufferSize);
        when(session.getApplicationBufferSize()).thenReturn(bufferSize);
        when(engine.getHandshakeStatus()).thenReturn(HandshakeStatus.NOT_HANDSHAKING);
        return engine;
    }
}
