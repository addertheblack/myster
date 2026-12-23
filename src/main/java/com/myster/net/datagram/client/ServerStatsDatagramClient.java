package com.myster.net.datagram.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.PublicKey;
import java.util.Optional;

import com.myster.cid.ServerCid;
import com.myster.net.PublicAddressObservations;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.transaction.Transaction;

/** One-way request and common decoder for both UDP stats replies. */
public class ServerStatsDatagramClient implements StandardDatagramClientImpl<ServerStatsCard> {
    private final PublicAddressObservations observations;
    private final long generation;

    public ServerStatsDatagramClient(PublicAddressObservations observations) {
        this.observations = observations;
        generation = observations.generation();
    }

    @Override
    public ServerStatsCard getObjectFromTransaction(Transaction transaction) throws IOException {
        return read(transaction, Optional.empty());
    }

    @Override
    public ServerStatsCard getAuthenticatedReply(Transaction transaction, PublicKey peerKey) throws IOException {
        return read(transaction, Optional.of(peerKey));
    }

    private ServerStatsCard read(Transaction transaction, Optional<PublicKey> key) throws IOException {
        try (var in = new MysterDataInputStream(new ByteArrayInputStream(transaction.getData()))) {
            var card = ServerStatsCard.decode(in.readMessagePack(), false);
            if (key.isPresent()) {
                if (!card.identity().equals(key)) {
                    throw new IOException("Stats identity differs from authenticated peer");
                }
                card.destination().ifPresent(destination ->
                        observations.record(generation, destination, PublicAddressObservations.Direction.REPLY,
                                            ServerCid.fromPublicKey(key.get()), transaction.getAddress().getInetAddress()));
            }
            return card;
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
