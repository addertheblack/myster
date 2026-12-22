package com.myster.net.server.datagram;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import com.myster.access.AccessListReader;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.datagram.DatagramConstants;
import com.myster.net.server.TopTenReply;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.tracker.Tracker;
import com.myster.transaction.Transaction;
import com.myster.transaction.TransactionProtocol;
import com.myster.transaction.TransactionSender;

/** Transaction 10 uses the authenticated caller and observed source family. */
public class TopTenDatagramServer implements TransactionProtocol {
    private final TopTenReply reply;

    public TopTenDatagramServer(Tracker tracker, AccessListReader access) {
        reply = new TopTenReply(tracker, access);
    }

    @Override
    public int getTransactionCode() {
        return DatagramConstants.TOP_TEN_TRANSACTION_CODE;
    }

    @Override
    public void transactionReceived(TransactionSender sender, Transaction transaction, Object transactionObject)
            throws BadPacketException {
        try (var in = new MysterDataInputStream(new ByteArrayInputStream(transaction.getData()))) {
            var bytes = reply.encode(in.readType(), transaction.getAddress(), transaction.callerCid());
            sender.sendTransaction(new Transaction(transaction, bytes, DatagramConstants.NO_ERROR));
        } catch (IOException ex) {
            throw new BadPacketException("Invalid Top Ten request", ex);
        }
    }
}
