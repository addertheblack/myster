package com.myster.tracker.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.myster.net.ServerAddressCandidate;
import org.junit.jupiter.api.Test;

class TestServerAddressCandidate {
    @Test
    void acceptsAndNormalizesIpv4AndDnsCandidates() {
        assertCandidate(" 127.000.0.1 ", "127.0.0.1");
        assertCandidate("127.0000.0010.00001:80", "127.0.10.1:80");
        assertCandidate("127.0.0.1:7000", "127.0.0.1:7000");
        assertCandidate("Example.COM", "example.com");
        assertCandidate("Example.COM:6669", "example.com");
        assertCandidate("sub-domain.example.com:1", "sub-domain.example.com:1");
    }

    @Test
    void equivalentIpv6LiteralsShareLookupAndAddressText() {
        for (String text : List.of("2001:0DB8:0000:0000:0000:0000:0000:0001",
                                   "2001:db8:0:0:0:0:0:1", "2001:db8::1",
                                   "[2001:DB8::0001]", "[2001:db8::1]:6669")) {
            assertCandidate(text, "2001:db8::1");
        }
        assertCandidate(" [2001:DB8::0001]:07000 ", "[2001:db8::1]:7000");
        assertCandidate("2001:db8::1:7000", "2001:db8::1:7000");
        assertCandidate("[::ffff:192.0.2.4]:7000", "192.0.2.4:7000");
        assertCandidate("[::1]:1", "[::1]:1");
    }

    @Test
    void rejectsSearchTextAndMalformedAddresses() {
        List<String> rejected = List.of(
                "", "server", "two words.com", "http://example.com", "example.com/path",
                ".example.com", "example..com", "example.com.", "-bad.example", "bad-.example",
                "bad_name.example", "999.1.1.1", "1.2.3", "1.2.3.4.5", "1..2.3",
                "example.com:", "example.com:nope", "example.com:0", "example.com:65536",
                "[::1", "::1]", "1::2::3", "[example.com]:80", "[::1]:+1", "[::1]:65536",
                "fe80::1", "[fe80::1%3]:7000", "::", "0.0.0.0");

        rejected.forEach(value -> assertTrue(
                ServerAddressCandidate.parse(value).isEmpty(), value));
    }

    private static void assertCandidate(String input, String normalized) {
        ServerAddressCandidate candidate = ServerAddressCandidate.parse(input).orElseThrow();
        assertEquals(normalized, candidate.lookupKey());
        assertEquals(normalized, candidate.addressText());
    }
}
