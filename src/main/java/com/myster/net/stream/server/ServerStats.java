package com.myster.net.stream.server;

/*
 * 
 * Title: Myster Open Source Author: Andrew Trumper Description: Generic Myster
 * Code
 * 
 * This code is under GPL
 * 
 * Copyright Andrew Trumper 2000-2001
 */

import java.io.IOException;
import java.util.function.Supplier;

import com.myster.net.MysterAddress;
import com.myster.net.ServerStatsCard;
import com.myster.net.server.ConnectionContext;
import com.myster.net.stream.StreamConstants;

/** Writes a one-way stats reply to the remote socket for TCP section 101. */
public class ServerStats extends ServerStreamHandler {
    public static final int NUMBER = StreamConstants.SERVER_STATS_SECTION_NUMBER;

    private final Supplier<ServerStatsCard.LocalServer> localServer;

    public ServerStats(Supplier<ServerStatsCard.LocalServer> localServer) {
        this.localServer = localServer;
    }

    @Override
    public int getSectionNumber() {
        return NUMBER;
    }

    @Override
    public void section(ConnectionContext context) throws IOException {
        var socket = context.socket();
        var target = new MysterAddress(socket.getInetAddress(), socket.getPort());
        socket.out.writeMessagePack(ServerStatsCard.reply(localServer.get(), target, context.fileManager(),
                                                          context.callerCid()));
    }
}
