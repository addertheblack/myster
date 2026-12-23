package com.myster.net;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.myster.access.AccessList;
import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.identity.Identity;
import com.myster.mml.MessagePak;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.datagram.client.BidirectionalServerStatsDatagramClient;
import com.myster.net.datagram.client.ServerStatsDatagramClient;
import com.myster.net.server.ConnectionContext;
import com.myster.net.server.datagram.BidirectionalServerStatsDatagramServer;
import com.myster.net.server.datagram.ServerStatsDatagramServer;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.net.stream.client.StandardSuiteStream;
import com.myster.net.stream.server.ServerStats;
import com.myster.tracker.MysterServerPool;
import com.myster.transaction.Transaction;
import com.myster.type.MysterType;

class TestServerStatsCard {
    private final PublicAddressObservations observations =
            new PublicAddressObservations(Clock.systemUTC(), new PeerAddressPolicy(true, true));
    private final FileTypeListManager files = mock(FileTypeListManager.class);
    private final Identity identity = mock(Identity.class);
    private final ServerStatsCard.LocalServer localServer =
            new ServerStatsCard.LocalServer("peer", "", 8000, identity, _ -> Optional.empty(), observations);

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", "2606:4700::1"})
    void fourWirePathsUseRealRemotePortAndIncludeBothFamilies(String ip) throws Exception {
        for (var address : new String[] {"8.8.8.8", "2606:4700::1"}) {
            observations.record(0, new MysterAddress(InetAddress.ofLiteral(address), 54111),
                    PublicAddressObservations.Direction.REPLY, new ServerCid(new byte[ServerCid.LENGTH]),
                    InetAddress.ofLiteral(address));
        }
        var target = new MysterAddress(InetAddress.ofLiteral(ip), 7000);
        var source = new MysterAddress(InetAddress.ofLiteral(ip), 53001);
        when(files.getFileTypeListing()).thenReturn(new MysterType[0]);
        var client = client(target);
        byte[] request = client.getDataForOutgoingPacket();
        assertCard(read(request), target);

        MysterType type = new MysterType(new byte[16]);
        when(files.getFileTypeListing()).thenReturn(new MysterType[] {type});
        when(files.hasInitialized(type)).thenReturn(false);
        var udp101 = new ServerStatsDatagramServer(() -> localServer, files);
        var udp102 = new BidirectionalServerStatsDatagramServer(() -> localServer, files, mock(MysterServerPool.class));
        for (var server : new ServerStatsDatagramServer[] {udp101, udp102}) {
            var transaction = mock(Transaction.class);
            when(transaction.getAddress()).thenReturn(source);
            when(transaction.getTransactionCode()).thenReturn(server.getTransactionCode());
            when(transaction.getData()).thenReturn(server == udp101 ? new byte[0] : request);
            var replies = new ArrayList<Transaction>();
            server.transactionReceived(replies::add, transaction, null);
            var card = read(replies.getFirst().getData());
            assertCard(card, source);
            assertTrue(card.getInt(ServerStatsCard.NUMBER_OF_FILES + type).isEmpty());
        }

        var bytes = new ByteArrayOutputStream();
        var socket = socket(new byte[0], bytes);
        when(socket.getInetAddress()).thenReturn(source.getInetAddress());
        when(socket.getPort()).thenReturn(source.getPort());
        new ServerStats(() -> localServer).section(new ConnectionContext(socket, new MysterAddress(source.getInetAddress()),
                null, null, files, Optional.empty()));
        assertCard(read(bytes.toByteArray()), source);
    }

    @Test
    void bothBuildersReturnCompleteCardsWithoutAnExtraEncodingStep() throws Exception {
        var target = MysterAddress.createMysterAddress("[2606:4700::1]:53001");
        when(files.getFileTypeListing()).thenReturn(new MysterType[0]);
        var full = ServerStatsCard.getServerStatsMessagePack(localServer, target, files, Optional.empty());
        var minimal = ServerStatsCard.getMinimalServerStatsMessagePack(localServer, target);

        var complete = decode(full);
        var startup = decode(minimal);
        for (var card : List.of(complete, startup)) {
            assertEquals(8000, card.port());
            assertEquals(Optional.of(target), card.destination());
            assertTrue(card.publicAddresses().isEmpty());
            assertEquals(Optional.of("peer"), card.name());
            assertEquals("", card.description());
            assertTrue(card.fileCounts().isEmpty());
        }
        assertEquals(Optional.of("1.0"), complete.version());
        assertTrue(startup.version().isEmpty());
        assertEquals(-1L, startup.uptime());
        assertEquals(1.0, startup.speed());
    }

    @Test
    void decodesMetadataAndKeepsZeroCountsDistinctFromMissingTypes() throws Exception {
        var stats = ServerStatsCard.getMinimalServerStatsMessagePack(localServer,
                MysterAddress.createMysterAddress("127.0.0.1:6666"));
        stats.putString(ServerStatsCard.SPEED, "12.5");
        stats.putLong(ServerStatsCard.UPTIME, 42L);
        stats.putString(ServerStatsCard.SERVER_DESCRIPTION, "🙂".repeat(256));
        var type = new MysterType(new byte[16]).toString();
        stats.putInt(ServerStatsCard.NUMBER_OF_FILES + type, 0);
        var card = decode(stats);
        assertEquals(12.5, card.speed());
        assertEquals(42L, card.uptime());
        assertEquals("🙂".repeat(255), card.description());
        assertEquals(Map.of(type, 0), card.fileCounts());
        assertThrows(UnsupportedOperationException.class, () -> card.fileCounts().clear());
    }

    @Test
    void invalidReplyIdentityCannotBecomeAnAnonymousServer() throws Exception {
        var stats = ServerStatsCard.getMinimalServerStatsMessagePack(localServer,
                MysterAddress.createMysterAddress("127.0.0.1:6666"));
        stats.putByteArray(ServerStatsCard.IDENTITY, new byte[] { 1, 2, 3 });
        assertThrows(BadPacketException.class, () -> ServerStatsCard.decode(stats, false));
    }

    @Test
    void outgoingCardDoesNotDisclosePrivateCountsToNonmember() throws Exception {
        var type = new MysterType(new byte[16]);
        when(files.getFileTypeListing()).thenReturn(new MysterType[] {type});
        when(files.hasInitialized(type)).thenReturn(true);
        when(files.getNumberOfFiles(type)).thenReturn(55);
        var list = mock(AccessList.class, RETURNS_DEEP_STUBS);
        when(list.getState().getPolicy().isListFilesPublic()).thenReturn(false);
        var server = new ServerStatsCard.LocalServer("peer", "", 8000, identity, _ -> Optional.of(list), observations);
        var client = new BidirectionalServerStatsDatagramClient(server, files,
                MysterAddress.createMysterAddress("8.8.8.8"), Optional.empty());
        assertTrue(read(client.getDataForOutgoingPacket()).getInt(ServerStatsCard.NUMBER_OF_FILES + type).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "string", "directory", "0", "-1", "65536"})
    void omittedPortsDefaultAndOnlyRepliesTolerateInvalidPorts(String value) throws Exception {
        var stats = MessagePak.newEmpty();
        stats.putString("/Destination", "8.8.8.8:54000");
        stats.putStringArray("/publicAddresses");
        if (value.equals("string")) {
            stats.putString("/Port", "7000");
        } else if (value.equals("directory")) {
            stats.putInt("/Port/value", 7000);
        } else if (!value.equals("missing")) {
            stats.putInt("/Port", Integer.parseInt(value));
        }
        if (value.equals("missing")) {
            assertEquals(MysterAddress.DEFAULT_PORT, decode(stats).port());
        } else {
            assertThrows(BadPacketException.class, () -> decode(stats));
        }
        var address = MysterAddress.createMysterAddress("8.8.8.8");
        var bytes = new ByteArrayOutputStream();
        new MysterDataOutputStream(bytes).writeMessagePack(stats);
        var packet = mock(Transaction.class);
        when(packet.getData()).thenReturn(bytes.toByteArray());
        for (var codec : new ServerStatsDatagramClient[] {new ServerStatsDatagramClient(observations), client(address)}) {
            var decoded = codec.getObjectFromTransaction(packet);
            assertEquals(6669, decoded.port());
        }
        var stream = new ByteArrayOutputStream();
        stream.write(1);
        stream.write(bytes.toByteArray());
        var decoded = StandardSuiteStream.getServerStats(socket(stream.toByteArray(), new ByteArrayOutputStream()),
                                                         observations);
        assertEquals(6669, decoded.port());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void addressFieldsAreIndependentlyOptional(boolean request) throws Exception {
        var stats = MessagePak.newEmpty();
        stats.putInt(ServerStatsCard.PORT, 8000);
        var card = ServerStatsCard.decode(MessagePak.fromBytes(stats.toBytes()), request);
        assertTrue(card.destination().isEmpty());
        assertTrue(card.publicAddresses().isEmpty());
        assertEquals(8000, card.port());

        stats.putStringArray(ServerStatsCard.PUBLIC_ADDRESSES, "8.8.8.8:8000");
        card = ServerStatsCard.decode(MessagePak.fromBytes(stats.toBytes()), request);
        assertTrue(card.destination().isEmpty());
        assertEquals(List.of(MysterAddress.createMysterAddress("8.8.8.8:8000")), card.publicAddresses());

        stats.remove(ServerStatsCard.PUBLIC_ADDRESSES);
        stats.putString(ServerStatsCard.DESTINATION, "[::1]:54000");
        card = ServerStatsCard.decode(MessagePak.fromBytes(stats.toBytes()), request);
        assertEquals(Optional.of(MysterAddress.createMysterAddress("[::1]:54000")), card.destination());
        assertTrue(card.publicAddresses().isEmpty());
    }

    @Test
    void malformedFieldsFailAndSpecialHintsAreSkippedIndividually() throws Exception {
        var card = MessagePak.newEmpty();
        card.putInt("/Port", 8000);
        card.putInt("/Destination", 123);
        assertThrows(BadPacketException.class, () -> decode(card));
        card.putString("/Destination", "1".repeat(65));
        assertThrows(BadPacketException.class, () -> decode(card));
        card.putString("/Destination", "ff02::fb");
        card.putString("/publicAddresses", "wrong type");
        assertThrows(BadPacketException.class, () -> decode(card));
        card.putStringArray("/publicAddresses", "host.example:8000");
        assertThrows(BadPacketException.class, () -> decode(card));
        card.putStringArray("/publicAddresses", java.util.Collections.nCopies(9, "8.8.8.8:8000").toArray(String[]::new));
        assertThrows(BadPacketException.class, () -> decode(card));
        card.putStringArray("/publicAddresses", "224.0.0.251:8000", "[fe80::1]:8000", "1.1.1.1:7000",
                            "10.0.0.1:8000", "8.8.8.8:8000", "[::ffff:8.8.8.8]:8000");
        assertEquals(List.of(MysterAddress.createMysterAddress("8.8.8.8:8000")), decode(card).publicAddresses());
        card.putString("/Destination", "localhost:7777");
        assertThrows(BadPacketException.class, () -> decode(card));
    }

    private ServerStatsCard decode(MessagePak card) throws IOException {
        return ServerStatsCard.decode(MessagePak.fromBytes(card.toBytes()), true);
    }

    private BidirectionalServerStatsDatagramClient client(MysterAddress target) {
        return new BidirectionalServerStatsDatagramClient(localServer, files, target, Optional.empty());
    }

    private static MessagePak read(byte[] payload) throws IOException {
        return new MysterDataInputStream(new ByteArrayInputStream(payload)).readMessagePack();
    }

    private static MysterSocket socket(byte[] input, ByteArrayOutputStream out) {
        return mock(MysterSocket.class, withSettings().useConstructor(
                new MysterDataInputStream(new ByteArrayInputStream(input)), new MysterDataOutputStream(out)));
    }

    private static void assertCard(MessagePak card, MysterAddress destination) {
        assertEquals(8000, card.getInt("/Port").orElseThrow());
        assertEquals(destination.toString(), card.getString("/Destination").orElseThrow());
        assertEquals(java.util.Set.of("8.8.8.8:8000", "[2606:4700::1]:8000"),
                     java.util.Set.of(card.getStringArray("/publicAddresses").orElseThrow()));
    }
}
