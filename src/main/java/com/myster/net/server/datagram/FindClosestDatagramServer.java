package com.myster.net.server.datagram;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import com.myster.cid.ServerCid;
import com.myster.mml.MessagePak;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.datagram.DatagramConstants;
import com.myster.threedns.ThreeDnsAddressCandidateSet;
import com.myster.threedns.ThreeDnsAddressCandidate;
import com.myster.tracker.MysterServerPool;
import com.myster.transaction.Transaction;
import com.myster.transaction.TransactionProtocol;
import com.myster.transaction.TransactionSender;

/** Serves one-hop 3DNS closest-node queries from the local live server pool. */
public class FindClosestDatagramServer implements TransactionProtocol {
    private static final String SCHEMA_VERSION = "/schemaVersion";
    private static final String TARGET_CID = "/targetCid";
    private static final String PER_SIDE_LIMIT = "/perSideLimit";

    private final MysterServerPool pool;

    public FindClosestDatagramServer(MysterServerPool pool) {
        this.pool = java.util.Objects.requireNonNull(pool, "pool");
    }

    @Override
    public int getTransactionCode() {
        return DatagramConstants.THREE_DNS_FIND_CLOSEST_TRANSACTION_CODE;
    }

    @Override
    public void transactionReceived(TransactionSender sender,
                                    Transaction transaction,
                                    Object transactionObject)
            throws BadPacketException {
        try {
            MessagePak request = MessagePak.fromBytes(transaction.getData());
            requireSchemaVersion(request);
            byte[] targetBytes = request.getByteArray(TARGET_CID)
                    .orElseThrow(() -> new BadPacketException("Missing 3DNS target CID"));
            if (targetBytes.length != ServerCid.LENGTH) {
                throw new BadPacketException("3DNS target CID must be 16 bytes");
            }

            int requestedLimit = request.getInt(PER_SIDE_LIMIT)
                    .orElse(ThreeDnsAddressCandidateSet.DEFAULT_PER_SIDE_LIMIT);
            int limit = ThreeDnsAddressCandidateSet.normalizePerSideLimit(requestedLimit);
            var neighbors = pool.findClosestForDiscovery(new ServerCid(targetBytes), limit, transaction.getAddress());

            MessagePak response = MessagePak.newEmpty();
            response.putInt(SCHEMA_VERSION, ThreeDnsAddressCandidateSet.SCHEMA_VERSION);

            Optional<ThreeDnsAddressCandidate> exact = neighbors.exact();
            response.putInt("/exactCount", exact.isPresent() ? 1 : 0);
            exact.ifPresent(candidate -> writeCandidate(response, "/exact", candidate));

            writeCandidates(response, "/left", neighbors.left());
            writeCandidates(response, "/right", neighbors.right());

            byte[] encoded = response.toBytes();
            if (encoded.length > ThreeDnsAddressCandidateSet.MAX_RESPONSE_BYTES) {
                throw new BadPacketException("3DNS FIND_CLOSEST response exceeds byte limit");
            }
            sender.sendTransaction(new Transaction(transaction, encoded, DatagramConstants.NO_ERROR));
        } catch (BadPacketException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BadPacketException("Bad 3DNS FIND_CLOSEST packet: " + ex.getMessage());
        }
    }

    private static void requireSchemaVersion(MessagePak request) throws BadPacketException {
        int schemaVersion = request.getInt(SCHEMA_VERSION)
                .orElseThrow(() -> new BadPacketException("Missing 3DNS schema version"));
        if (schemaVersion != ThreeDnsAddressCandidateSet.SCHEMA_VERSION) {
            throw new BadPacketException("Unsupported 3DNS schema version: " + schemaVersion);
        }
    }

    private static void writeCandidates(MessagePak response,
                                        String groupPath,
                                        List<ThreeDnsAddressCandidate> candidates) {
        response.putInt(groupPath + "Count", candidates.size());
        for (int index = 0; index < candidates.size(); index++) {
            writeCandidate(response, groupPath + "/" + index, candidates.get(index));
        }
    }

    private static void writeCandidate(MessagePak response, String path, ThreeDnsAddressCandidate candidate) {
        response.putByteArray(path + "/publicKey", candidate.identity().getPublicKey().getEncoded());
        response.putString(path + "/ip", candidate.address().getIP());
        response.putInt(path + "/port", candidate.address().getPort());
    }
}
