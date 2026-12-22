package com.myster.net.datagram.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Optional;

import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.mml.MessagePak;
import com.myster.net.MysterAddress;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.net.stream.server.NotInitializedException;

/**
 * Client-side implementation of bidirectional server stats exchange.
 *
 * <p>This client sends our server stats in the request payload and receives
 * the remote server's stats in the response payload. This allows both parties
 * to learn about each other in a single round-trip transaction.
 *
 * <p>The primary use case is NAT traversal: when we connect to a remote server,
 * we can advertise our actual server port (which may differ from our UDP source
 * port due to NAT), and simultaneously learn about the remote server's stats.
 *
 * <p>This is the client-side counterpart to {@link com.myster.net.server.datagram.BidirectionalServerStatsDatagramServer}.
 */
public class BidirectionalServerStatsDatagramClient extends ServerStatsDatagramClient {
    private final ServerStatsCard.LocalServer server;
    private final FileTypeListManager files;
    private final MysterAddress target;
    private final Optional<ServerCid> recipient;

    /** An empty recipient identity limits this request to public file counts. */
    public BidirectionalServerStatsDatagramClient(ServerStatsCard.LocalServer server, FileTypeListManager files,
                                                   MysterAddress target, Optional<ServerCid> recipient) {
        super(server.observations());
        this.server = server;
        this.files = files;
        this.target = target;
        this.recipient = recipient;
    }

    @Override
    public int getCode() {
        return DatagramConstants.BIDIRECTIONAL_SERVER_STATS_TRANSACTION_CODE;
    }

    /**
     * Generates the outgoing packet data containing our server stats.
     *
     * <p>The caller must ensure all shared file lists are initialized before
     * selecting transaction {@code 102}. Serialization failures abort the
     * datagram call instead of emitting an invalid payload.
     *
     * @return serialized MessagePak containing our server stats
     * @throws IOException if the business card cannot be serialized
     * @throws IllegalStateException if transaction {@code 102} was selected
     *         before all shared file lists were initialized
     */
    @Override
    public byte[] getDataForOutgoingPacket() throws IOException {
        try {
            return serialize(ServerStatsCard.getServerStatsMessagePack(server, target, files, recipient));
        } catch (NotInitializedException exception) {
            throw new IllegalStateException(
                    "Transaction 102 requires initialized shared file lists", exception);
        }
    }

    private static byte[] serialize(MessagePak serverStats) throws IOException {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try (var out = new MysterDataOutputStream(byteOut)) {
            out.writeMessagePack(serverStats);
        }
        return byteOut.toByteArray();
    }
}
