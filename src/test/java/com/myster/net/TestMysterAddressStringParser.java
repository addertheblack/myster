package com.myster.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

class TestMysterAddressStringParser {
    @Test
    void eventThreadCanParseNamesButCannotResolveThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var parsed = MysterAddressStringParser.parse("LocalHost:7000").orElseThrow();
            assertEquals("localhost", parsed.host());
            assertEquals(7000, parsed.port());
            var failure = assertThrows(UnknownHostException.class, parsed::resolve);
            assertEquals("Cannot resolve Myster address on the event thread: localhost", failure.getMessage());
            assertThrows(UnknownHostException.class, () -> MysterAddress.createMysterAddress("localhost:7000"));
        });
    }

    @Test
    void separatesNamesAndPortsWithoutDns() {
        assertParsed(" Example.COM ", "example.com", 6669);
        assertParsed("example.com:6669", "example.com", 6669);
        assertParsed("example.com:0007000", "example.com", 7000);
        assertParsed("local-host:65535", "local-host", 65535);
        assertParsed("127.000.0.1:1", "127.0.0.1", 1);
        assertParsed("[2001:db8::1]", "2001:db8::1", 6669);
        assertParsed("2001:db8::1:7000", "2001:db8::1:7000", 6669);
        assertParsed("[2001:DB8::0001]:7000", "2001:db8::1", 7000);
        assertParsed("[::ffff:c000:204]:65535", "192.0.2.4", 65535);
    }

    private static void assertParsed(String input, String host, int port) {
        var parsed = MysterAddressStringParser.parse(input).orElseThrow();
        assertEquals(host, parsed.host(), input);
        assertEquals(port, parsed.port(), input);
    }

    @Test
    void parsesLinkLocalIpv6WithOrWithoutAPort() {
        assertParsed("fe80::1", "fe80::1", 6669);
        assertParsed("[FE80::0001]:7000", "fe80::1", 7000);
        var expected = new MysterAddress(InetAddress.ofLiteral("fe80::1"), 7000);
        assertEquals(expected, MysterAddressStringParser.parseNumeric("[fe80::1]:7000").orElseThrow());
        assertEquals(expected, MysterAddressStringParser.parseIp("fe80::1", 7000).orElseThrow());
    }

    @Test
    void invalidSyntaxCannotFallThroughToDns() {
        assertTrue(MysterAddressStringParser.parse(null).isEmpty());
        for (String invalid : List.of("", " ", ":", ":7000", "example.com:", "host:1.0", "host:0",
                "example.com:+80", "a b", "example.com/path", "ftp://example.com", "example.com:４２",
                "host:-1", "127.1", "256.1.2.3", "127.0.0.1:65536", "example.com:99999999999999",
                "[]", "[example.com]", "[127.0.0.1]:80", "[::1", "[[::1]]", "[::1]]:1",
                "[::1]:80/", "[::1]extra", "[::1]:1:1", "1:::2", "1::2::3", "1:2:3:4:5:6:7:8:9",
                "2001:db8::00001", "00000::1", "[::ffff:0000.1.2.3]:80", "1::2:00000:3",
                "[fe80::1%en0]:7", "[::1%2]:80", "example.com%3")) {
            assertTrue(MysterAddressStringParser.parse(invalid).isEmpty(), invalid);
        }
    }

    @Test
    void canonicalTextUsesTheFirstLongestRunAndPreservesSingleZeros() throws Exception {
        assertFormatted("0:0:0:0:0:0:0:0", "::");
        assertFormatted("0:0:0:0:0:0:0:1", "::1");
        assertFormatted("2001:db8:0:0:0:0:0:0", "2001:db8::");
        assertFormatted("2001:DB8:0:0:1:0:0:1", "2001:db8::1:0:0:1");
        assertFormatted("2001:db8::1:0:0:0", "2001:db8:0:0:1::");
        assertFormatted("2001:DB8::1:2:3:4:5", "2001:db8:0:1:2:3:4:5");
        assertFormatted("2001:0DB8:1:2:3:0004:5:006A", "2001:db8:1:2:3:4:5:6a");
    }

    private static void assertFormatted(String input, String canonical) throws Exception {
        InetAddress ip = InetAddress.ofLiteral(input);
        var address = new MysterAddress(ip);
        assertEquals(canonical, address.getIP());
        assertEquals(canonical, address.toString());
        assertEquals("[" + canonical + "]:6669", address.toStringWithPort());
        assertEquals("[" + canonical + "]:7000", new MysterAddress(ip, 7000).toString());
        assertEquals(address, MysterAddress.createMysterAddress(input));
        assertEquals(address, MysterAddress.createMysterAddress(address.toStringWithPort()));
    }

    @Test
    void roundTripsEveryPlacementOfZeroGroupsAtDefaultAndCustomPorts() throws Exception {
        var random = new Random(5952);
        for (int mask = 0; mask < 256; mask++) {
            String[] groups = new String[8];
            for (int i = 0; i < groups.length; i++) {
                int value = (mask & (1 << i)) == 0 ? 0 : random.nextInt(1, 0x8000);
                groups[i] = String.format(Locale.ROOT, "%04X", value);
            }
            String expanded = String.join(":", groups);
            InetAddress ip = InetAddress.ofLiteral(expanded);
            for (int port : new int[] { 6669, 65535 }) {
                var expected = new MysterAddress(ip, port);
                assertRoundTrip(expected, expanded);
                for (int start = 0; start < groups.length; start++) {
                    if (!groups[start].equals("0000")) {
                        continue;
                    }
                    int end = start + 1;
                    while (end < groups.length && groups[end].equals("0000")) {
                        end++;
                    }
                    String left = String.join(":", Arrays.copyOfRange(groups, 0, start));
                    String right = String.join(":", Arrays.copyOfRange(groups, end, groups.length));
                    assertRoundTrip(expected, left + "::" + right);
                }
            }
        }
    }

    private static void assertRoundTrip(MysterAddress expected, String literal) throws Exception {
        String text = "[" + literal + "]:" + expected.getPort();
        var actual = MysterAddress.createMysterAddress(text);
        assertEquals(expected, actual, text);
        assertEquals(expected.hashCode(), actual.hashCode(), text);
        assertEquals(expected.toString(), actual.toString(), text);
        assertEquals(expected, MysterAddress.createMysterAddress(actual.toString()), text);
    }
}
