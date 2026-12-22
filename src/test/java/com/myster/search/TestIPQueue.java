package com.myster.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.myster.net.MysterAddress;

class TestIPQueue {
    @Test
    void skipsWildcardsAndDeduplicatesEquivalentSpellingsThroughoutTheCrawl() throws Exception {
        var queue = new IPQueue(new com.myster.net.PeerAddressPolicy(true, true));
        for (String input : List.of("::", "0.0.0.0", "[::ffff:0.0.0.0]:7000",
                                   "[2001:DB8:0:0:0:0:0:1]:6669", "[2001:db8::1]:7000")) {
            queue.addIP(MysterAddress.createMysterAddress(input));
        }
        assertEquals("2001:db8::1", queue.getNextIP().toString());
        queue.addIP(MysterAddress.createMysterAddress("2001:db8::1"));
        assertEquals("[2001:db8::1]:7000", queue.getNextIP().toString());
        assertNull(queue.getNextIP());
    }
}
