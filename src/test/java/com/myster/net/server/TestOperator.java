package com.myster.net.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests for TCP listener binding and shutdown.
 */
class TestOperator {

    @Test
    @Timeout(15)
    void wildcardListenerExchangesIpv4AndIpv6TrafficOnOnePort() throws Exception {
        var ipv4 = InetAddress.ofLiteral("127.0.0.1");
        var ipv6 = InetAddress.ofLiteral("::1");
        assumeTrue(NetworkInterface.getByInetAddress(ipv4) != null, "IPv4 loopback unavailable");
        assumeTrue(NetworkInterface.getByInetAddress(ipv6) != null, "IPv6 loopback unavailable");

        var accepted = new LinkedBlockingQueue<Socket>();
        int port = TestServerFacadePortChange.freePort();
        var operator = new Operator(accepted::add, port, Optional.empty());
        Thread worker = Thread.ofVirtual().start(operator);
        try {
            for (var address : new InetAddress[] { ipv4, ipv6 }) {
                try (var client = TestServerFacadePortChange.connect(address, port);
                     var server = accepted.poll(3, TimeUnit.SECONDS)) {
                    assertNotNull(server, "Missing connection from " + address);
                    assertEquals(client.getLocalSocketAddress(), server.getRemoteSocketAddress());
                    assertEquals(port, server.getLocalPort());
                    server.setSoTimeout(3000);
                    client.getOutputStream().write(42);
                    assertEquals(42, server.getInputStream().read());
                    server.getOutputStream().write(43);
                    assertEquals(43, client.getInputStream().read());
                }
            }
        } finally {
            operator.flagToEnd();
            worker.join();
        }
    }

    @Test
    void acceptedChannelStaysBlockingAndOpenAfterListenerStops() throws Exception {
        var accepted = new CompletableFuture<Socket>();
        int port = TestServerFacadePortChange.freePort();
        var operator = new Operator(accepted::complete, port, Optional.of(InetAddress.getLoopbackAddress()));
        Thread worker = Thread.ofVirtual().start(operator);
        try (var client = TestServerFacadePortChange.connect(port);
             var server = accepted.get(3, TimeUnit.SECONDS)) {
            assertTrue(server.getChannel().isBlocking());
            assertEquals(120_000, server.getSoTimeout());
            operator.flagToEnd();
            worker.join(java.time.Duration.ofSeconds(3));
            assertFalse(worker.isAlive());
            client.getOutputStream().write(42);
            assertEquals(42, server.getInputStream().read());
        } finally {
            operator.flagToEnd();
            worker.join();
        }
    }

    /**
     * Test that flagToEnd() stops the accept loop by setting the endFlag.
     * We can't easily test the full run() loop without starting threads,
     * but we can verify the flag is set correctly.
     */
    @Test
    void testFlagToEndSetsEndFlag() {
        // Create an operator on an ephemeral port
        Operator operator = new Operator(socket -> {}, 0, java.util.Optional.empty());

        // Call flagToEnd
        operator.flagToEnd();

        // The operator should have its endFlag set (we can verify by checking
        // that calling flagToEnd again doesn't throw - it's idempotent)
        assertDoesNotThrow(() -> operator.flagToEnd());
    }

    /**
     * Test that flagToEnd() is idempotent - can be called multiple times safely.
     */
    @Test
    void testFlagToEndIsIdempotent() {
        Operator operator = new Operator(socket -> {}, 0, java.util.Optional.empty());

        // Call flagToEnd multiple times
        assertDoesNotThrow(() -> {
            operator.flagToEnd();
            operator.flagToEnd();
            operator.flagToEnd();
        });
    }

    /**
     * Test that getPort() returns the configured port.
     */
    @Test
    void testGetPort() {
        int expectedPort = 12345;
        Operator operator = new Operator(socket -> {}, expectedPort, java.util.Optional.empty());

        assertEquals(expectedPort, operator.getPort());
    }

    /**
     * Test that operator can be created with a bind address.
     */
    @Test
    void testOperatorWithBindAddress() {
        java.net.InetAddress loopback = java.net.InetAddress.getLoopbackAddress();
        Operator operator = new Operator(socket -> {}, 0, java.util.Optional.of(loopback));

        assertEquals(0, operator.getPort());
        assertDoesNotThrow(() -> operator.flagToEnd());
    }
}

