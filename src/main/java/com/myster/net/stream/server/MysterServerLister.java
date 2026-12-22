package com.myster.net.stream.server;

import java.io.IOException;

import com.myster.access.AccessListReader;
import com.myster.net.MysterAddress;
import com.myster.net.server.ConnectionContext;
import com.myster.net.server.TopTenReply;
import com.myster.net.stream.StreamConstants;
import com.myster.tracker.Tracker;

/** Section 10 returns the same type-scoped referrals as UDP transaction 10. */
public class MysterServerLister extends ServerStreamHandler {
    public static final int NUMBER = StreamConstants.TOP_TEN_SECTION_NUMBER;

    private final TopTenReply reply;

    public MysterServerLister(Tracker tracker, AccessListReader accessListReader) {
        reply = new TopTenReply(tracker, accessListReader);
    }

    public int getSectionNumber() {
        return NUMBER;
    }

    @Override
    public void section(ConnectionContext context) throws IOException {
        var socket = context.socket();
        var requester = new MysterAddress(socket.getInetAddress());
        socket.out.write(reply.encode(socket.in.readType(), requester, context.callerCid()));
    }
}
