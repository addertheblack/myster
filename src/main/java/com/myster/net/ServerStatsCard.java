package com.myster.net;

import java.io.IOException;
import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.myster.access.AccessEnforcementUtils;
import com.myster.access.AccessListReader;
import com.myster.application.MysterGlobals;
import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.identity.Identity;
import com.myster.mml.MessagePak;
import com.myster.net.datagram.BadPacketException;
import com.myster.net.stream.server.NotInitializedException;
import com.myster.pref.MysterPreferences;
import com.myster.type.MysterType;

/**
 * Builds complete stats cards for TCP and UDP 101 replies and both directions of UDP 102.
 * The decoded identity is a claim until checked against the authenticated peer.
 * Startup cards may omit the version, uptime, speed and file counts. Missing uptime
 * is -1, missing speed is 1, and a missing type is distinct from a count of zero.
 *
 * @param advertisedPort the sender's port, defaulting to 6669 when omitted.
 *        Empty only for a reply with an explicitly invalid port.
 * @param destination the sender's observation of the recipient, if supplied
 * @param publicAddresses public route hints, empty when omitted
 * @param fileCounts visible file counts keyed by the type's hexadecimal string
 */
public record ServerStatsCard(Optional<Integer> advertisedPort,
                              Optional<MysterAddress> destination,
                              List<MysterAddress> publicAddresses,
                              Optional<PublicKey> identity,
                              Optional<String> version,
                              Optional<String> name,
                              String description,
                              long uptime,
                              double speed,
                              Map<String, Integer> fileCounts) {
    public static final String NUMBER_OF_FILES = "/NumberOfFiles/";
    public static final String MYSTER_VERSION = "/MysterVersion";
    public static final String SPEED = "/Speed";
    public static final String SERVER_NAME = "/ServerName";
    public static final String SERVER_DESCRIPTION = "/ServerDescription";
    public static final String IDENTITY = "/Identity";
    public static final String UPTIME = "/Uptime";
    public static final String PORT = "/Port";
    public static final String DESTINATION = "/Destination";
    public static final String PUBLIC_ADDRESSES = "/publicAddresses";
    public static final int MAX_ADDRESSES = 8;
    private static final int MAX_LENGTH = 64;

    public ServerStatsCard {
        publicAddresses = List.copyOf(publicAddresses);
        fileCounts = Collections.unmodifiableMap(new LinkedHashMap<>(fileCounts));
    }

    /** Invalid reply ports fall back to the default for initial contact only. */
    public int port() {
        return advertisedPort.orElse(MysterAddress.DEFAULT_PORT);
    }

    /** Use the observed peer IP with its advertised listening port. */
    public MysterAddress serviceAddress(InetAddress source) {
        return new MysterAddress(source, port());
    }

    /** Settings for one send, shared by full and startup replies if a file list is unavailable. */
    public record LocalServer(String name, String description, int port, Identity identity,
                              AccessListReader access, PublicAddressObservations observations) {}

    /** All responders send a minimal card while visible file lists are initializing. */
    public static MessagePak reply(LocalServer server, MysterAddress target, FileTypeListManager files,
                                   Optional<ServerCid> caller) throws IOException {
        try {
            return getServerStatsMessagePack(server, target, files, caller);
        } catch (NotInitializedException startup) {
            return getMinimalServerStatsMessagePack(server, target);
        }
    }

    /**
     * Builds a full card for a request or reply, including the actual destination.
     * @throws NotInitializedException if a visible file list is still initializing
     * @throws IOException if the local or destination port is invalid
     */
    public static MessagePak getServerStatsMessagePack(LocalServer server, MysterAddress target,
                                                        FileTypeListManager files, Optional<ServerCid> recipient)
            throws IOException {
        MessagePak stats = MessagePak.newEmpty();
        String speed = MysterPreferences.getInstance().query(MysterGlobals.SPEEDPATH);

        if (!speed.isEmpty()) {
            stats.putString(SPEED, speed);
        }

        stats.putString(MYSTER_VERSION, "1.0");
        getNumberOfFilesMessagePack(stats, files, recipient, server.access());

        if (server.name() != null && !server.name().isEmpty()) {
            stats.putString(SERVER_NAME, server.name());
        }

        stats.putString(SERVER_DESCRIPTION, ServerDescriptionUtils.truncate(server.description()));
        server.identity().getMainIdentity().ifPresent(pair ->
                stats.putByteArray(IDENTITY, pair.getPublic().getEncoded()));
        stats.putLong(UPTIME, System.currentTimeMillis() - MysterGlobals.getLaunchedTime());
        stats.putInt(PORT, server.port());

        return encode(stats, target, server.observations());
    }

    /** Startup replies retain addressing, description and any available name and identity. */
    public static MessagePak getMinimalServerStatsMessagePack(LocalServer server, MysterAddress target)
            throws IOException {
        MessagePak stats = MessagePak.newEmpty();

        stats.putInt(PORT, server.port());
        stats.putString(SERVER_DESCRIPTION, ServerDescriptionUtils.truncate(server.description()));

        if (server.name() != null && !server.name().isBlank()) {
            stats.putString(SERVER_NAME, server.name());
        }

        if (server.identity() != null) {
            server.identity().getMainIdentity().ifPresent(pair ->
                    stats.putByteArray(IDENTITY, pair.getPublic().getEncoded()));
        }

        return encode(stats, target, server.observations());
    }

    /** Check visibility before inspecting a type, including its initialization state. */
    private static void getNumberOfFilesMessagePack(MessagePak stats,
                                                    FileTypeListManager files,
                                                    Optional<ServerCid> recipient,
                                                    AccessListReader access) {
        for (MysterType type : files.getFileTypeListing()) {
            if (!AccessEnforcementUtils.isAllowed(type, recipient, access)) {
                continue;
            }

            if (!files.hasInitialized(type)) {
                throw new NotInitializedException("File list not initialized", type);
            }

            stats.putInt(NUMBER_OF_FILES + type, files.getNumberOfFiles(type));
        }
    }

    private static MessagePak encode(MessagePak stats, MysterAddress target, PublicAddressObservations observations)
            throws IOException {
        int port = advertisedPort(stats).orElseThrow(() -> new IOException("Invalid local service port"));

        if (!MysterAddressStringParser.isPortValid(target.getPort())) {
            throw new IOException("Invalid stats destination port");
        }

        stats.putString(DESTINATION, target.toString());
        stats.putStringArray(PUBLIC_ADDRESSES, observations.addresses(port).stream()
                .map(MysterAddress::toString).toArray(String[]::new));

        return stats;
    }

    // Typed getters return empty for both absent and mistyped fields.
    private static boolean hasField(MessagePak stats, String path) {
        return stats.isAValue(path) || stats.isADirectory(path);
    }

    /** An omitted /Port advertises the default. Only an explicitly invalid port returns empty. */
    private static Optional<Integer> advertisedPort(MessagePak stats) {
        if (!hasField(stats, PORT)) {
            return Optional.of(MysterAddress.DEFAULT_PORT);
        }
        return stats.getInt(PORT).filter(MysterAddressStringParser::isPortValid);
    }

    /** An omitted port means 6669. Only replies tolerate an explicitly invalid port. */
    public static ServerStatsCard decode(MessagePak stats, boolean request) throws BadPacketException {
        var advertised = advertisedPort(stats);

        if (request && advertised.isEmpty()) {
            throw new BadPacketException("Invalid business card port, expected an integer in the range 1..65535");
        }

        int port = advertised.orElse(MysterAddress.DEFAULT_PORT);

        double speed;
        try {
            speed = Double.parseDouble(stats.getString(SPEED).orElse("1"));
            if (!Double.isFinite(speed)) {
                throw new BadPacketException("Nonfinite server speed");
            }
        } catch (NumberFormatException ex) {
            throw new BadPacketException("Invalid server speed", ex);
        }

        Optional<MysterAddress> target = Optional.empty();
        if (hasField(stats, DESTINATION)) {
            var text = stats.getString(DESTINATION)
                    .orElseThrow(() -> new BadPacketException("Invalid stats destination type"));
            target = Optional.of(numeric(text));
        }
        var entries = hasField(stats, PUBLIC_ADDRESSES)
                ? stats.getStringArray(PUBLIC_ADDRESSES)
                        .orElseThrow(() -> new BadPacketException("Invalid public addresses"))
                : new String[0];

        if (entries.length > MAX_ADDRESSES) {
            throw new BadPacketException("Too many public addresses");
        }

        List<MysterAddress> hints = new ArrayList<>();
        for (String entry : entries) {
            var address = numeric(entry);
            if (address.getPort() == port && PeerAddressPolicy.isPublic(address) && !hints.contains(address)) {
                hints.add(address);
            }
        }

        var counts = new LinkedHashMap<String, Integer>();
        if (stats.isADirectory(NUMBER_OF_FILES)) {
            for (var type : stats.list(NUMBER_OF_FILES)) {
                stats.getInt(NUMBER_OF_FILES + type).ifPresent(count -> counts.put(type, count));
            }
        }

        return new ServerStatsCard(advertised, target, hints, decodeIdentity(stats),
                stats.getString(MYSTER_VERSION), stats.getString(SERVER_NAME),
                ServerDescriptionUtils.truncate(stats.getString(SERVER_DESCRIPTION).orElse("")),
                stats.getLong(UPTIME).orElse(-1L), speed, counts);
    }

    private static Optional<PublicKey> decodeIdentity(MessagePak stats) throws BadPacketException {
        var encoded = stats.getByteArray(IDENTITY);
        if (encoded.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded.get())));
        } catch (GeneralSecurityException ex) {
            throw new BadPacketException("Business card contains an invalid identity", ex);
        }
    }

    private static MysterAddress numeric(String text) throws BadPacketException {
        if (text == null || text.length() > MAX_LENGTH) {
            throw new BadPacketException("Missing or oversized stats address");
        }

        // TODO: Fix to support hostnames in addition to numeric addresses
        return MysterAddressStringParser.parseNumeric(text)
                .orElseThrow(() -> new BadPacketException("Invalid numeric stats address"));
    }
}
