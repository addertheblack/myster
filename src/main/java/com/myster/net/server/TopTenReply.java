package com.myster.net.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Optional;

import com.myster.access.AccessEnforcementUtils;
import com.myster.access.AccessListReader;
import com.myster.cid.ServerCid;
import com.myster.net.MysterAddress;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.tracker.MysterIdentity;
import com.myster.tracker.Tracker;
import com.myster.type.MysterType;

/** Identical type visibility, ranking and UTF payload for section and transaction 10. */
public final class TopTenReply {
    private static final int MAX_SERVERS = 100;
    private static final int MAX_BYTES = 4096;
    private final Tracker tracker;
    private final AccessListReader access;

    public TopTenReply(Tracker tracker, AccessListReader access) {
        this.tracker = tracker;
        this.access = access;
    }

    public byte[] encode(MysterType type, MysterAddress requester, Optional<ServerCid> caller) throws IOException {
        if (!AccessEnforcementUtils.isAllowed(type, caller, access)) {
            return new byte[2];
        }

        tracker.addIp(requester);

        return encode(type, requester, MAX_BYTES);
    }

    byte[] encode(MysterType type, MysterAddress requester, int budget) throws IOException {
        var servers = tracker.getAll(type);
        if (servers == null) {
            return new byte[2];
        }

        var bytes = new ByteArrayOutputStream();
        var seen = new HashSet<MysterIdentity>();
        try (var out = new MysterDataOutputStream(bytes)) {
            for (var server : servers) {
                if (!server.isUp() || server.isUntried() || seen.contains(server.getIdentity())) {
                    continue;
                }

                var address = tracker.selectDiscoveryAddress(server.getIdentity(), requester);
                if (address.isEmpty()) {
                    continue;
                }

                // Canonical numeric tokens are ASCII. Reserve both UTF length prefixes.
                String token = address.get().toString();
                if (bytes.size() + token.length() + 4 > budget) {
                    break;
                }

                out.writeUTF(token);
                seen.add(server.getIdentity());

                if (seen.size() == MAX_SERVERS) {
                    break;
                }
            }

            out.writeUTF("");
        }

        return bytes.toByteArray();
    }
}
