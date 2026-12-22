package com.myster.net.server.datagram;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.function.Supplier;

import com.myster.filemanager.FileTypeListManager;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.transaction.Transaction;
import com.myster.transaction.TransactionProtocol;
import com.myster.transaction.TransactionSender;

/** One-way UDP stats. Both transactions reply to the original transport address. */
public class ServerStatsDatagramServer implements TransactionProtocol {
    protected final Supplier<ServerStatsCard.LocalServer> localServer;
    private final FileTypeListManager files;

    public ServerStatsDatagramServer(Supplier<ServerStatsCard.LocalServer> localServer, FileTypeListManager files) {
        this.localServer = localServer;
        this.files = files;
    }

    @Override
    public int getTransactionCode() {
        return DatagramConstants.SERVER_STATS_TRANSACTION_CODE;
    }

    @Override
    public void transactionReceived(TransactionSender sender, Transaction transaction, Object transactionObject)
            throws BadPacketException {
        sendReply(sender, transaction, localServer.get());
    }

    protected void sendReply(TransactionSender sender, Transaction transaction, ServerStatsCard.LocalServer server)
            throws BadPacketException {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new MysterDataOutputStream(bytes)) {
                out.writeMessagePack(ServerStatsCard.reply(server, transaction.getAddress(), files,
                                                           transaction.callerCid()));
            }
            sender.sendTransaction(new Transaction(transaction, bytes.toByteArray(), DatagramConstants.NO_ERROR));
        } catch (IOException ex) {
            throw new BadPacketException("Cannot encode stats reply", ex);
        }
    }
}
