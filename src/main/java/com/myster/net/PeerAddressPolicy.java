package com.myster.net;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.StandardProtocolFamily;
import java.nio.channels.DatagramChannel;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Separates local family support, referral visibility and public address learning.
 * Readers use a cached snapshot and never enumerate interfaces during a lookup.
 */
public final class PeerAddressPolicy {
    // IANA IPv4/IPv6 Special-Purpose Address Registries. Exclude entire special blocks,
    // including globally reachable exceptions. IPv6 public hints require global unicast.
    private static final List<Prefix> EXCLUDED = List.of(
            "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16",
            "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.31.196.0/24", "192.52.193.0/24",
            "192.88.99.0/24", "192.168.0.0/16", "192.175.48.0/24", "198.18.0.0/15",
            "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/3",
            "2001::/23", "2001:db8::/32", "2002::/16", "2620:4f:8000::/48", "3fff::/20")
            .stream().map(Prefix::parse).toList();

    private static final PeerAddressPolicy SYSTEM = new PeerAddressPolicy();

    private record Prefix(InetAddress local, int bits, int index, InetAddress broadcast) {
        static Prefix parse(String cidr) {
            String[] parts = cidr.split("/");
            return new Prefix(InetAddress.ofLiteral(parts[0]), Integer.parseInt(parts[1]), 0, null);
        }

        boolean contains(InetAddress ip) {
            byte[] a = local.getAddress();
            byte[] b = ip.getAddress();
            int bytes = bits / 8;
            if (a.length != b.length || bits < 0 || bits > a.length * 8
                    || !Arrays.equals(a, 0, bytes, b, 0, bytes)) {
                return false;
            }
            int rest = bits % 8;
            return rest == 0 || ((a[bytes] ^ b[bytes]) & (0xff << (8 - rest))) == 0;
        }
    }

    private record Network(boolean ipv4, boolean ipv6, boolean loop4, boolean loop6, Set<Prefix> links) {}
    private volatile Network network;

    private PeerAddressPolicy() {
        // Local connections are possible before the first interface snapshot at startup.
        network = new Network(false, false, true, true, Set.of());
    }

    /** Fixed family capabilities and optional local interface prefixes for isolated networks and tests. */
    public PeerAddressPolicy(boolean ipv4, boolean ipv6, String... prefixes) {
        network = new Network(ipv4, ipv6, ipv4, ipv6,
                              Arrays.stream(prefixes).map(Prefix::parse).collect(Collectors.toSet()));
    }

    public static PeerAddressPolicy system() {
        return SYSTEM;
    }

    /** Refresh on a worker before bootstrap and periodically thereafter. Keep the last snapshot on failure. */
    public boolean refresh() {
        try {
            Set<Prefix> links = new java.util.HashSet<>();
            boolean loop4 = false;
            boolean loop6 = false;
            for (NetworkInterface nic : NetworkInterface.networkInterfaces().toList()) {
                if (!nic.isUp()) {
                    continue;
                }
                for (var address : nic.getInterfaceAddresses()) {
                    if (address.getAddress().isLoopbackAddress()) {
                        loop4 |= address.getAddress() instanceof Inet4Address;
                        loop6 |= address.getAddress() instanceof Inet6Address;
                    } else if (!nic.isLoopback()) {
                        links.add(new Prefix(address.getAddress(), address.getNetworkPrefixLength(),
                                             nic.getIndex(), address.getBroadcast()));
                    }
                }
            }

            boolean v4 = links.stream().anyMatch(p -> p.local instanceof Inet4Address);
            boolean v6 = links.stream().anyMatch(p -> p.local instanceof Inet6Address && !p.local.isLinkLocalAddress());
            boolean inet = (v4 || loop4) && available(StandardProtocolFamily.INET);
            boolean inet6 = (v6 || loop6) && available(StandardProtocolFamily.INET6);
            var next = new Network(v4 && inet, v6 && inet6, loop4 && inet, loop6 && inet6, Set.copyOf(links));
            if (!network.equals(next)) {
                network = next;
                return true;
            }
        } catch (IOException ignored) {
            // A transient interface enumeration failure says nothing about either family.
        }
        return false;
    }

    private static boolean available(StandardProtocolFamily family) throws IOException {
        try (var channel = DatagramChannel.open(family)) {
            return channel.isOpen();
        } catch (UnsupportedOperationException unavailable) {
            return false;
        }
    }

    /** Public unicast only. MysterAddress normalizes IPv4-mapped literals before classification. */
    public static boolean isPublic(MysterAddress address) {
        InetAddress ip = address.getInetAddress();
        if (ip instanceof Inet6Address v6 && (v6.getScopeId() != 0 || (v6.getAddress()[0] & 0xe0) != 0x20)) {
            return false;
        }

        return MysterAddressStringParser.isPortValid(address.getPort())
                && EXCLUDED.stream().noneMatch(prefix -> prefix.contains(ip));
    }

    public static boolean isPrivate(InetAddress ip) {
        return ip instanceof Inet4Address ? ip.isSiteLocalAddress() : (ip.getAddress()[0] & 0xfe) == 0xfc;
    }

    /** Local connections may use loopback even with no external interface. */
    public boolean supports(MysterAddress address) {
        InetAddress ip = address.getInetAddress();
        Network snapshot = network;

        if (!MysterAddressStringParser.isPortValid(address.getPort()) || ip.isAnyLocalAddress()
                || ip.isMulticastAddress() || ip instanceof Inet6Address && ip.isLinkLocalAddress()
                || ip instanceof Inet4Address && (ip.getAddress()[0] & 0xff) >= 240
                || snapshot.links.stream().anyMatch(link -> ip.equals(link.broadcast))) {
            return false;
        }

        if (ip.isLoopbackAddress()) {
            return ip instanceof Inet4Address ? snapshot.loop4 : snapshot.loop6;
        }

        return ip instanceof Inet4Address ? snapshot.ipv4 : snapshot.ipv6;
    }

    /** Tracker entries must identify a remote peer, even when local connections are available. */
    public boolean supportsRemotePeer(MysterAddress address) {
        return !address.getInetAddress().isLoopbackAddress() && supports(address);
    }

    /** Private referrals stay on the local prefix shared by the requester and candidate. */
    public boolean canShare(MysterAddress address, InetAddress requester) {
        InetAddress ip = address.getInetAddress();
        return supports(address) && (isPublic(address) || isPrivate(ip) && network.links.stream()
                .anyMatch(link -> link.bits > 0 && link.contains(requester) && link.contains(ip)));
    }
}
