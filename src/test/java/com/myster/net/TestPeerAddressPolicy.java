package com.myster.net;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import java.util.List;

import org.junit.jupiter.api.Test;

class TestPeerAddressPolicy {
    @Test
    void excludesSpecialSpaceAndMappedAliases() {
        for (var ip : List.of("0.0.0.0", "10.0.0.1", "100.64.0.1", "100.127.255.255", "127.0.0.1",
                "169.254.1.2", "172.31.0.1", "192.0.0.9", "192.0.2.1", "192.31.196.1", "192.52.193.2",
                "192.88.99.1", "192.168.1.1", "192.175.48.2", "198.19.0.1", "198.51.100.2", "203.0.113.2",
                "224.0.0.251", "239.0.0.1", "240.0.0.1", "255.255.255.255", "::", "::1", "::ffff:127.0.0.1",
                "64:ff9b::1", "100::1", "2001:1ff::1", "2001:db8::1", "2002::1", "2620:4f:8000::1",
                "3fff:fff::1", "5f00::1", "fd00::1", "fe80::1", "ff02::fb", "ff0e::1")) {
            assertFalse(PeerAddressPolicy.isPublic(address(ip)), ip);
        }
        for (var ip : List.of("100.63.255.255", "100.128.0.0", "8.8.8.8", "::ffff:8.8.8.8", "2606:4700::1")) {
            assertTrue(PeerAddressPolicy.isPublic(address(ip)), ip);
        }
    }

    @Test
    void localAndPublicHaveDifferentVisibility() {
        var policy = new PeerAddressPolicy(true, true, "10.1.0.2/23", "fd00::2/64");
        assertTrue(policy.canShare(address("10.1.1.5"), InetAddress.ofLiteral("10.1.0.4")));
        assertFalse(policy.canShare(address("10.1.1.5"), InetAddress.ofLiteral("10.1.2.4")));
        assertTrue(policy.canShare(address("fd00::1"), InetAddress.ofLiteral("fd00::3")));
        assertFalse(policy.canShare(address("fd00::1"), InetAddress.ofLiteral("2606::1")));
        assertFalse(policy.supports(address("ff02::fb")));
        assertFalse(policy.supports(address("fe80::1")));
        assertTrue(policy.supports(address("::1")));
        assertFalse(policy.supports(address("224.0.0.251")));
        assertFalse(new PeerAddressPolicy(true, false).supports(address("2606::1")));
        assertFalse(new PeerAddressPolicy(false, true).supports(address("8.8.8.8")));
        assertFalse(new PeerAddressPolicy(true, false).supports(address("::1")));
        assertFalse(new PeerAddressPolicy(false, true).supports(address("127.0.0.1")));
        assertTrue(MysterAddressStringParser.parseNumeric("host.example:7000").isEmpty());
        assertTrue(MysterAddressStringParser.parseIp("127.1", 7000).isEmpty());
        assertTrue(MysterAddressStringParser.parseIp("[2606::1]", 7000).isEmpty());
        assertTrue(MysterAddressStringParser.parseIp("1.2.3.4:7000", 7000).isEmpty());
    }

    private MysterAddress address(String ip) {
        return MysterAddressStringParser.parseNumeric(ip).orElseThrow();
    }
}
