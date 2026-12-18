package com.myster.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.myster.cid.MysterTypeCid;
import com.myster.net.MysterAddress;
import com.myster.net.MysterSocket;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.datagram.client.TopTenDatagramClient;
import com.myster.net.server.ConnectionContext;
import com.myster.net.server.datagram.TopTenDatagramServer;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.net.stream.client.StandardSuiteStream;
import com.myster.net.stream.server.MysterServerLister;
import com.myster.tracker.MysterServer;
import com.myster.tracker.Tracker;
import com.myster.type.MysterType;

/** Checks the Top Ten wire format through the address parser used by crawlers. */
class TestTopTenProtocol {
    private final MysterType type = new MysterType(new byte[MysterTypeCid.LENGTH]);
    private final MysterAddress caller = new MysterAddress(InetAddress.ofLiteral("192.0.2.1"));

    @Test
    void bothTransportsPreserveMixedAddressTextAndOrder() throws Exception {
        var addresses = List.of(new MysterAddress(InetAddress.ofLiteral("192.0.2.2")),
                                new MysterAddress(InetAddress.ofLiteral("2001:db8::1")),
                                new MysterAddress(InetAddress.ofLiteral("2001:db8::2"), 7000),
                                new MysterAddress(InetAddress.ofLiteral("192.0.2.3"), 7001));
        var tracker = mock(Tracker.class);
        var servers = addresses.stream().map(TestTopTenProtocol::serverAt).toArray(MysterServer[]::new);
        when(tracker.getTop(type, 100)).thenReturn(servers);

        var client = new TopTenDatagramClient(type);
        byte[] request = client.getDataForOutgoingPacket();
        var replies = new ArrayList<Transaction>();
        new TopTenDatagramServer(tracker).transactionReceived(replies::add,
                new Transaction(caller, client.getCode(), 1, request), null);
        var expected = List.of("192.0.2.2", "2001:db8::1", "[2001:db8::2]:7000", "192.0.2.3:7001");
        var udp = List.of(client.getObjectFromTransaction(replies.getFirst()));

        // Section dispatch has already consumed the TCP section number. Both requests now contain the type.
        var response = new ByteArrayOutputStream();
        var socket = socket(request, response);
        when(socket.getInetAddress()).thenReturn(caller.getInetAddress());
        when(socket.getOutputStream()).thenReturn(socket.out);
        var context = new ConnectionContext(socket, caller, null, null, null, Optional.empty());
        new MysterServerLister(tracker, _ -> Optional.empty()).doSection(context);
        var tcp = readTcpReply(response.toByteArray());
        for (var reply : List.of(udp, tcp)) {
            assertEquals(expected, reply);
            for (int i = 0; i < addresses.size(); i++) {
                assertEquals(addresses.get(i), MysterAddress.createMysterAddress(reply.get(i)));
            }
        }
    }

    @Test
    void bothReadersPreserveBracketedIpv6BetweenIpv4Entries() throws Exception {
        var entries = List.of("192.0.2.2", "[2001:db8::1]:7000", "192.0.2.3:7001");
        byte[] payload = TopTenDatagramServer.getBytesFromStrings(entries.toArray(String[]::new));
        var client = new TopTenDatagramClient(type);
        var request = new Transaction(caller, client.getCode(), 1, client.getDataForOutgoingPacket());
        var reply = new Transaction(request, payload, DatagramConstants.NO_ERROR);
        assertEquals(entries, List.of(client.getObjectFromTransaction(reply)));

        var tcp = new ByteArrayOutputStream();
        tcp.write(1); // TCP section acknowledgement
        tcp.write(payload);
        assertEquals(entries, readTcpReply(tcp.toByteArray()));
    }

    private List<String> readTcpReply(byte[] bytes) throws Exception {
        return StandardSuiteStream.getTopServers(socket(bytes, new ByteArrayOutputStream()), type);
    }

    private static MysterSocket socket(byte[] input, ByteArrayOutputStream output) {
        return mock(MysterSocket.class, withSettings().useConstructor(
                new MysterDataInputStream(new ByteArrayInputStream(input)), new MysterDataOutputStream(output)));
    }

    private static MysterServer serverAt(MysterAddress address) {
        var server = mock(MysterServer.class);
        when(server.getUpAddresses()).thenReturn(new MysterAddress[] { address });
        when(server.getBestAddress()).thenReturn(Optional.of(address));
        return server;
    }
}
