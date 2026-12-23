package com.myster.net.server.datagram;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Logger;

import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.mml.MessagePak;
import com.myster.net.PublicAddressObservations.Direction;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.tracker.MysterServerPool;
import com.myster.tracker.PublicKeyIdentity;
import com.myster.transaction.Transaction;
import com.myster.transaction.TransactionSender;

/**
 * Server side datagram implementation of bidirectional server stats exchange.
 *
 * <p>Unlike the one-way {@link ServerStatsDatagramServer}, this implementation
 * receives the client's server stats in the request payload and returns our own
 * stats in the response. This allows both parties to learn about each other in
 * a single round-trip transaction.
 *
 * <p>When a bidirectional exchange is received:
 * <ol>
 *   <li>Parse the client's server stats from the request</li>
 *   <li>Extract the client's advertised port and identity</li>
 *   <li>Suggest the address/identity pair for expected-key verification by the pool</li>
 *   <li>Generate and return our own server stats in the response</li>
 * </ol>
 *
 * <p>This is particularly useful for NAT traversal scenarios where the client's
 * actual server port may differ from their source port in the UDP packet.
 */
public class BidirectionalServerStatsDatagramServer extends ServerStatsDatagramServer {
    private static final Logger log = Logger.getLogger(BidirectionalServerStatsDatagramServer.class.getName());

    private final MysterServerPool pool;

    public BidirectionalServerStatsDatagramServer(Supplier<ServerStatsCard.LocalServer> localServer,
                                                  FileTypeListManager files, MysterServerPool pool) {
        super(localServer, files);
        this.pool = pool;
    }

    @Override
    public int getTransactionCode() {
        return DatagramConstants.BIDIRECTIONAL_SERVER_STATS_TRANSACTION_CODE;
    }

    @Override
    public void transactionReceived(TransactionSender sender,
                                    Transaction transaction,
                                    Object transactionObject)
            throws BadPacketException {
        var server = localServer.get();
        var observations = server.observations();
        long generation = observations.generation();
        MessagePak clientStats = readClientStats(transaction);
        var card = ServerStatsCard.decode(clientStats, true);
        var source = transaction.getAddress().getInetAddress();
        var correctedAddress = card.serviceAddress(source);

        Optional<PublicKeyIdentity> advertisedIdentity = card.identity().map(PublicKeyIdentity::new);

        if (transaction.callerCid().isPresent() && advertisedIdentity.isPresent()) {
            ServerCid advertisedCid = ServerCid.fromPublicKey(
                    advertisedIdentity.get().getPublicKey());
            if (!transaction.callerCid().get().equals(advertisedCid)) {
                throw new BadPacketException(
                        "Business-card identity does not match authenticated caller");
            }
        }

        transaction.callerCid().ifPresent(cid -> card.destination().ifPresent(destination ->
                observations.record(generation, destination, Direction.REQUEST, cid, source)));
        if (advertisedIdentity.isPresent()) {
            var identity = advertisedIdentity.get();
            pool.suggestAddress(correctedAddress, identity);
            if (transaction.callerCid().isPresent()) {
                for (var hint : card.publicAddresses()) {
                    if (!hint.equals(correctedAddress)) {
                        pool.suggestAddress(hint, identity);
                    }
                }
            }
        } else {
            pool.suggestAddress(correctedAddress);
        }
        log.fine("Received bidirectional server stats from " + correctedAddress);

        sendReply(sender, transaction, server);
    }

    private static MessagePak readClientStats(Transaction transaction) throws BadPacketException {
        try (var in = new MysterDataInputStream(
                new ByteArrayInputStream(transaction.getData()))) {
            return in.readMessagePack();
        } catch (IOException exception) {
            throw new BadPacketException("Malformed business card: " + exception.getMessage());
        }
    }
}
