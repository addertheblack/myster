package com.myster.net.datagram.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.identity.Identity;
import com.myster.mml.MessagePak;
import com.myster.net.MysterAddress;
import com.myster.net.PublicAddressObservations;
import com.myster.net.ServerStatsCard;
import com.myster.net.client.ParamBuilder;
import com.myster.net.datagram.DataPacket;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.datagram.DatagramEncryptUtil;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.transaction.Transaction;
import com.myster.transaction.TransactionManager;
import com.myster.type.MysterType;
import org.mockito.Mockito;

class TestBidirectionalServerStatsDatagramClient {
    private static KeyPair keyPair;

    @BeforeAll
    static void createKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        keyPair = generator.generateKeyPair();
    }

    @Test
    void fullCardContainsLocalStatsAndUsesTransaction102() throws Exception {
        BidirectionalServerStatsDatagramClient client = newClient(initializedFileManager());

        MessagePak card = decode(client.getDataForOutgoingPacket());

        assertEquals(DatagramConstants.BIDIRECTIONAL_SERVER_STATS_TRANSACTION_CODE,
                     client.getCode());
        assertEquals(7001, card.getInt(ServerStatsCard.PORT).orElseThrow());
        assertEquals("client", card.getString(ServerStatsCard.SERVER_NAME).orElseThrow());
        assertEquals("Client description", card.getString(ServerStatsCard.SERVER_DESCRIPTION).orElseThrow());
        assertArrayEquals(keyPair.getPublic().getEncoded(),
                          card.getByteArray(ServerStatsCard.IDENTITY).orElseThrow());
        assertTrue(card.getString(ServerStatsCard.MYSTER_VERSION).isPresent());
    }

    @Test
    void fullAndMinimalStatsLimitDescriptionWithoutSplittingUnicodeCharacters() throws Exception {
        Identity identity = mock(Identity.class);
        String description = "🙂".repeat(256);

        var server = new ServerStatsCard.LocalServer("client", description, 7001, identity,
                                                      _ -> Optional.empty(), new PublicAddressObservations());
        var target = MysterAddress.createMysterAddress("127.0.0.1:7002");
        MessagePak full = ServerStatsCard.getServerStatsMessagePack(server, target, initializedFileManager(),
                                                                    Optional.empty());
        MessagePak minimal = ServerStatsCard.getMinimalServerStatsMessagePack(server, target);

        assertEquals("🙂".repeat(255), full.getString(ServerStatsCard.SERVER_DESCRIPTION).orElseThrow());
        assertEquals("🙂".repeat(255), minimal.getString(ServerStatsCard.SERVER_DESCRIPTION).orElseThrow());
    }

    @Test
    void uninitializedFileManagerIsIllegalForTransaction102() {
        MysterType type = new MysterType(new byte[16]);
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenReturn(new MysterType[] { type });
        when(fileManager.hasInitialized(type)).thenReturn(false);

        assertThrows(IllegalStateException.class,
                     () -> newClient(fileManager).getDataForOutgoingPacket());
    }

    @Test
    void buildFailureDoesNotProduceAnEmptyPacket() {
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenThrow(new IllegalStateException("broken"));

        assertThrows(IllegalStateException.class,
                     () -> newClient(fileManager).getDataForOutgoingPacket());
    }

    @Test
    void wrapperPropagatesUnexpectedInitializationFailure() throws Exception {
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenThrow(new IllegalStateException("broken"));
        PublicKeyLookup lookup = mock(PublicKeyLookup.class);
        MysterAddress address = MysterAddress.createMysterAddress("127.0.0.1:7002");
        when(lookup.getCached(address)).thenReturn(Optional.empty());
        TransactionManager transactionManager = mock(TransactionManager.class);
        MysterDatagramImpl datagram = new MysterDatagramImpl(transactionManager,
                                                             Mockito.mock(UDPPingClient.class),
                                                             lookup,
                                                             () -> "client",
                                                             () -> "Client description",
                                                             () -> 7001,
                                                             Mockito.mock(Identity.class),
                                                             fileManager, new PublicAddressObservations(), _ -> Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> datagram.getBidirectionalServerStats(new ParamBuilder(address)));

        org.mockito.Mockito.verifyNoInteractions(transactionManager);
    }

    @Test
    void datagramWrapperUses101UntilLocalStatsInitializeThenUses102() throws Exception {
        MysterType type = new MysterType(new byte[16]);
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenReturn(new MysterType[] { type });
        when(fileManager.hasInitialized(type)).thenReturn(false, true);
        PublicKeyLookup lookup = mock(PublicKeyLookup.class);
        MysterAddress address = MysterAddress.createMysterAddress("127.0.0.1:7002");
        when(lookup.getCached(address)).thenReturn(Optional.empty());
        AtomicInteger transactionCode = new AtomicInteger();
        TransactionManager transactionManager = mock(TransactionManager.class);
        when(transactionManager.sendTransaction(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    transactionCode.set(invocation.getArgument(1));
                    return 1;
                });
        Identity identity = mock(Identity.class);
        when(identity.getMainIdentity()).thenReturn(Optional.of(keyPair));
        MysterDatagramImpl datagram = new MysterDatagramImpl(transactionManager,
                                                             Mockito.mock(UDPPingClient.class),
                                                             lookup,
                                                             () -> "client",
                                                             () -> "Client description",
                                                             () -> 7001,
                                                             identity,
                                                             fileManager, new PublicAddressObservations(), _ -> Optional.empty());

        datagram.getBidirectionalServerStats(new ParamBuilder(address));
        assertEquals(DatagramConstants.SERVER_STATS_TRANSACTION_CODE, transactionCode.get());

        datagram.getBidirectionalServerStats(new ParamBuilder(address));
        assertEquals(DatagramConstants.BIDIRECTIONAL_SERVER_STATS_TRANSACTION_CODE,
                     transactionCode.get());
        verify(transactionManager, org.mockito.Mockito.times(2)).sendTransaction(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void preInitialization101PreservesExpectedKeyEncryption() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair serverKeyPair = generator.generateKeyPair();
        MysterType type = new MysterType(new byte[16]);
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenReturn(new MysterType[] { type });
        when(fileManager.hasInitialized(type)).thenReturn(false);
        TransactionManager transactionManager = mock(TransactionManager.class);
        org.mockito.ArgumentCaptor<DataPacket> packet =
                org.mockito.ArgumentCaptor.forClass(DataPacket.class);
        AtomicInteger transactionCode = new AtomicInteger();
        when(transactionManager.sendTransaction(
                packet.capture(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    transactionCode.set(invocation.getArgument(1));
                    return 1;
                });
        MysterAddress address = MysterAddress.createMysterAddress("127.0.0.1:7002");
        MysterDatagramImpl datagram = new MysterDatagramImpl(transactionManager,
                                                             Mockito.mock(UDPPingClient.class),
                                                             Mockito.mock(PublicKeyLookup.class),
                                                             () -> "client",
                                                             () -> "Client description",
                                                             () -> 7001,
                                                             null,
                                                             fileManager, new PublicAddressObservations(), _ -> Optional.empty());

        datagram.getBidirectionalServerStats(new ParamBuilder(address)
                .withExpectedServerPublicKey(serverKeyPair.getPublic()));

        assertEquals(DatagramConstants.STLS_CODE, transactionCode.get());
        DatagramEncryptUtil.R decrypted = DatagramEncryptUtil.decryptRequestPacket(
                packet.getValue().getData(), keyLookup(serverKeyPair));
        ByteBuffer innerPayload = ByteBuffer.wrap(decrypted.payload);
        assertEquals(DatagramConstants.SERVER_STATS_TRANSACTION_CODE,
                     innerPayload.getInt());
        assertEquals(0, innerPayload.remaining());
    }

    @Test
    void responseParserReturnsRemoteStatsAndRejectsMalformedData() throws Exception {
        BidirectionalServerStatsDatagramClient client = newClient(initializedFileManager());
        MessagePak response = MessagePak.newEmpty();
        response.putString(ServerStatsCard.SERVER_NAME, "remote");
        response.putInt(ServerStatsCard.PORT, 7002);
        response.putString("/Destination", "127.0.0.1:53124");
        response.putStringArray("/publicAddresses");
        Transaction transaction = mock(Transaction.class);
        when(transaction.getData()).thenReturn(encode(response));

        MessagePak parsed = client.getObjectFromTransaction(transaction);

        assertEquals("remote", parsed.getString(ServerStatsCard.SERVER_NAME).orElseThrow());
        assertEquals(7002, parsed.getInt(ServerStatsCard.PORT).orElseThrow());

        when(transaction.getData()).thenReturn(new byte[] { 0, 0, 0, 10, 1 });
        assertThrows(java.io.IOException.class,
                     () -> client.getObjectFromTransaction(transaction));
    }

    private static BidirectionalServerStatsDatagramClient newClient(
            FileTypeListManager fileManager) {
        Identity identity = mock(Identity.class);
        when(identity.getMainIdentity()).thenReturn(Optional.of(keyPair));
        var server = new ServerStatsCard.LocalServer("client", "Client description", 7001, identity,
                                                      _ -> Optional.empty(), new PublicAddressObservations());
        return new BidirectionalServerStatsDatagramClient(server, fileManager,
                new MysterAddress(java.net.InetAddress.ofLiteral("127.0.0.1"), 7002), Optional.empty());
    }

    private static FileTypeListManager initializedFileManager() {
        FileTypeListManager fileManager = mock(FileTypeListManager.class);
        when(fileManager.getFileTypeListing()).thenReturn(new MysterType[0]);
        return fileManager;
    }

    private static MessagePak decode(byte[] bytes) throws Exception {
        try (var in = new MysterDataInputStream(new ByteArrayInputStream(bytes))) {
            return in.readMessagePack();
        }
    }

    private static byte[] encode(MessagePak messagePak) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var out = new MysterDataOutputStream(bytes)) {
            out.writeMessagePack(messagePak);
        }
        return bytes.toByteArray();
    }

    private static DatagramEncryptUtil.Lookup keyLookup(KeyPair keyPair) {
        return new DatagramEncryptUtil.Lookup() {
            @Override
            public Optional<PublicKey> findPublicKey(ServerCid serverCid) {
                return Optional.empty();
            }

            @Override
            public Optional<KeyPair> getServerKeyPair(Object serverId) {
                return Optional.of(keyPair);
            }
        };
    }
}
