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
import com.myster.cid.ServerCid;
import com.myster.access.AccessList;
import com.myster.access.AccessListReader;
import com.myster.net.datagram.DatagramEncryptUtil;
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
        when(tracker.getAll(type)).thenReturn(List.of(servers));
        for (int i = 0; i < servers.length; i++) {
            when(tracker.selectDiscoveryAddress(servers[i].getIdentity(), caller)).thenReturn(Optional.of(addresses.get(i)));
        }

        var client = new TopTenDatagramClient(type);
        byte[] request = client.getDataForOutgoingPacket();
        var replies = new ArrayList<Transaction>();
        new TopTenDatagramServer(tracker, _ -> Optional.empty()).transactionReceived(replies::add,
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
        var data = new ByteArrayOutputStream();
        try (var out = new MysterDataOutputStream(data)) {
            for (String entry : entries) {
                out.writeUTF(entry);
            }
            out.writeUTF("");
        }
        byte[] payload = data.toByteArray();
        var client = new TopTenDatagramClient(type);
        var request = new Transaction(caller, client.getCode(), 1, client.getDataForOutgoingPacket());
        var reply = new Transaction(request, payload, DatagramConstants.NO_ERROR);
        assertEquals(entries, List.of(client.getObjectFromTransaction(reply)));

        var tcp = new ByteArrayOutputStream();
        tcp.write(1); // TCP section acknowledgement
        tcp.write(payload);
        assertEquals(entries, readTcpReply(tcp.toByteArray()));
    }

    @Test
    void privateMembershipAndEmptyListAgreeByteForByte() throws Exception {
        var list = mock(AccessList.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        var member = new ServerCid(new byte[ServerCid.LENGTH]);
        when(list.getState().getPolicy().isListFilesPublic()).thenReturn(false);
        when(list.getState().isMember(member)).thenReturn(true);
        var tracker = mock(Tracker.class);
        var address = MysterAddress.createMysterAddress("8.8.8.8");
        var server = serverAt(address);
        var hidden = serverAt(MysterAddress.createMysterAddress("127.0.0.1"));
        when(tracker.getAll(type)).thenReturn(List.of(hidden, server, server));
        when(tracker.selectDiscoveryAddress(server.getIdentity(), caller)).thenReturn(Optional.of(address));
        AccessListReader access = _ -> Optional.of(list);
        byte[] other = new byte[ServerCid.LENGTH];
        other[0] = 1;
        assertEquals(List.of(), compare(tracker, access, Optional.of(new ServerCid(other))));
        assertEquals(List.of(), compare(tracker, access, Optional.empty()));
        assertEquals(List.of("8.8.8.8"), compare(tracker, access, Optional.of(member)));
        when(tracker.getAll(type)).thenReturn(null);
        assertEquals(List.of(), compare(tracker, access, Optional.of(member)));
    }

    @Test
    void countAndByteLimitsPreserveWholeEntriesAndEncryptedFraming() throws Exception {
        var tracker = mock(Tracker.class);
        var servers = new ArrayList<MysterServer>();
        when(tracker.getAll(type)).thenReturn(servers);
        AccessListReader access = _ -> Optional.empty();
        for (int i = 1; i <= 101; i++) {
            var address = MysterAddress.createMysterAddress("8.8.8." + i);
            var server = serverAt(address);
            servers.add(server);
            when(tracker.selectDiscoveryAddress(server.getIdentity(), caller)).thenReturn(Optional.of(address));
        }
        assertEquals(100, compare(tracker, access, Optional.empty()).size());
        int i = 0;
        for (var server : servers) {
            var address = MysterAddress.createMysterAddress("[2606:aaaa:bbbb:cccc:dddd:eeee:ffff:" +
                    Integer.toHexString(0x1000 + i++) + "]:65000");
            when(tracker.selectDiscoveryAddress(server.getIdentity(), caller)).thenReturn(Optional.of(address));
        }
        var results = compare(tracker, access, Optional.empty());
        int size = results.stream().mapToInt(token -> token.length() + 2).sum() + 2;
        org.junit.jupiter.api.Assertions.assertTrue(size <= 4096 && size + results.getFirst().length() + 2 > 4096);
        var key = java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var encrypted = DatagramEncryptUtil.encryptResponsePacket(new byte[4096], new byte[32], Optional.of(key));
        var request = new Transaction(caller, DatagramConstants.STLS_CODE, 1, new byte[0]);
        var framed = new Transaction(request, encrypted, DatagramConstants.NO_ERROR);
        org.junit.jupiter.api.Assertions.assertTrue(framed.getBytes().length < 65507);
    }

    private List<String> compare(Tracker tracker, AccessListReader access, Optional<ServerCid> cid) throws Exception {
        var client = new TopTenDatagramClient(type);
        var request = new Transaction(caller, client.getCode(), 1, client.getDataForOutgoingPacket()).withCallerCid(cid);
        var replies = new ArrayList<Transaction>();
        new TopTenDatagramServer(tracker, access).transactionReceived(replies::add, request, null);
        var response = new ByteArrayOutputStream();
        var socket = socket(request.getData(), response);
        when(socket.getInetAddress()).thenReturn(caller.getInetAddress());
        new MysterServerLister(tracker, access).doSection(new ConnectionContext(socket, caller, null, null, null, cid));
        byte[] tcp = response.toByteArray();
        org.junit.jupiter.api.Assertions.assertArrayEquals(replies.getFirst().getData(),
                java.util.Arrays.copyOfRange(tcp, 1, tcp.length));
        return readTcpReply(tcp);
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
        when(server.isUp()).thenReturn(true);
        when(server.getIdentity()).thenReturn(new com.myster.tracker.MysterAddressIdentity(address));
        when(server.getUpAddresses()).thenReturn(new MysterAddress[] { address });
        when(server.getBestAddress()).thenReturn(Optional.of(address));
        return server;
    }
}
