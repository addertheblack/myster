package com.myster.net.datagram.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Optional;

import com.myster.cid.ServerCid;
import com.myster.mml.MessagePak;
import com.myster.net.PublicAddressObservations;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.transaction.Transaction;

/** One-way request and common decoder for both UDP stats replies. */
public class ServerStatsDatagramClient implements StandardDatagramClientImpl<MessagePak> {
    private final PublicAddressObservations observations;
    private final long generation;

    public ServerStatsDatagramClient(PublicAddressObservations observations) {
        this.observations = observations;
        generation = observations.generation();
    }

    @Override
    public MessagePak getObjectFromTransaction(Transaction transaction) throws IOException {
        return read(transaction, Optional.empty());
    }

    @Override
    public MessagePak getAuthenticatedReply(Transaction transaction, PublicKey peerKey) throws IOException {
        return read(transaction, Optional.of(peerKey));
    }

    private MessagePak read(Transaction transaction, Optional<PublicKey> key) throws IOException {
        try (var in = new MysterDataInputStream(new ByteArrayInputStream(transaction.getData()))) {
            var stats = in.readMessagePack();

            recordObservedPublicAddresses(transaction, key, stats);

            return stats;
        }
    }

    private void recordObservedPublicAddresses(Transaction transaction, Optional<PublicKey> key, MessagePak stats) throws IOException {
        var card = ServerStatsCard.decode(stats, false);
        if (key.isPresent()) {
            var peer = key.get();
            if (stats.getByteArray(ServerStatsCard.IDENTITY).filter(b -> Arrays.equals(b, peer.getEncoded())).isEmpty()) {
                throw new IOException("Stats identity differs from authenticated peer");
            }
            observations.record(generation, card.destination(), PublicAddressObservations.Direction.REPLY,
                                ServerCid.fromPublicKey(peer), transaction.getAddress().getInetAddress());
        }
    }

    @Override
    public byte[] getDataForOutgoingPacket() throws IOException {
        return new byte[0];
    }

    @Override
    public int getCode() {
        return DatagramConstants.SERVER_STATS_TRANSACTION_CODE;
    }
}
