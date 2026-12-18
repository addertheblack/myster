package com.myster.net;

import static com.myster.net.MysterAddress.createMysterAddress;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

class TestMysterAddress {
    @Test
    void numericAddressesNeedNoDnsOnTheEventThread() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String text : List.of("127.0.0.1:7000", "[::1]:7000", "2001:db8::1")) {
                var address = assertDoesNotThrow(() -> createMysterAddress(text));
                assertEquals(text, address.toString());
            }
        });
    }

    @Test
    void equivalentInputsAndTypedAddressesShareOneKey() throws Exception {
        byte[] bytes = HexFormat.of().parseHex("20010db8000000000000000000000001");
        var key = new MysterAddress(InetAddress.getByAddress(bytes));
        var named = new MysterAddress(InetAddress.getByAddress("example.test", bytes), 6669);
        var map = new HashMap<MysterAddress, String>();
        var keys = new HashSet<MysterAddress>();
        map.put(key, "server");
        keys.add(key);
        keys.add(named);
        assertEquals(key, named);

        for (String input : List.of("2001:0DB8:0000:0000:0000:0000:0000:0001",
                                    "2001:db8:0:0:0:0:0:1", "2001:db8::1",
                                    "[2001:DB8::0001]", "[2001:db8::1]:6669")) {
            var parsed = createMysterAddress(input);
            assertArrayEquals(bytes, parsed.getInetAddress().getAddress());
            assertEquals(6669, parsed.getPort());
            assertEquals(parsed, named);
            assertEquals(key, parsed);
            assertEquals(parsed, key);
            assertEquals(key.hashCode(), parsed.hashCode());
            assertEquals("server", map.get(parsed));
            assertEquals("2001:db8::1", parsed.toString());
            keys.add(parsed);
        }
        assertEquals(1, keys.size());
        for (String input : List.of("[2001:db8::1]:7000", "2001:db8::1:7000")) {
            var distinct = createMysterAddress(input);
            assertNotEquals(key, distinct);
            assertEquals(input, distinct.toString());
            keys.add(distinct);
            map.put(distinct, input);
        }
        assertEquals(3, keys.size());
        assertEquals(3, map.size());
        assertEquals(6669, createMysterAddress("2001:db8::1:7000").getPort());
        assertEquals(7000, createMysterAddress("[2001:db8::1]:7000").getPort());
    }

    @Test
    void mappedAddressNormalizesEvenWhenExplicitlyConstructedAsIpv6() throws Exception {
        byte[] bytes = HexFormat.of().parseHex("00000000000000000000ffffc0000204");
        var typed = new MysterAddress(Inet6Address.getByAddress(null, bytes, -1), 7000);
        var parsed = createMysterAddress("[::ffff:192.0.2.4]:7000");
        var nativeV4 = createMysterAddress("192.0.2.4:7000");
        assertEquals(nativeV4, parsed);
        assertEquals(nativeV4, typed);
        assertEquals(1, new HashSet<>(List.of(typed, parsed, nativeV4)).size());
        assertEquals("192.0.2.4:7000", typed.toString());
    }

    @Test
    void globalAddressWithAnInterfaceHasTheSameCanonicalText() throws Exception {
        var plain = createMysterAddress("[2001:db8::1]:7000");
        byte[] bytes = plain.getInetAddress().getAddress();
        var withInterface = new MysterAddress(Inet6Address.getByAddress(null, bytes, 3), 7000);
        assertEquals(plain, withInterface);
        assertEquals(plain.toString(), withInterface.toString());
        assertEquals(plain, createMysterAddress(withInterface.toString()));
    }

    @Test
    void realNameResolutionPreservesTheSuppliedPort() throws Exception {
        assertEquals(6669, createMysterAddress("localhost").getPort());
        assertEquals(7000, createMysterAddress("localhost:7000").getPort());
    }

    @Test
    void preservesIpv4TextAndRejectsInvalidHostAndPort() throws Exception {
        assertEquals("127.0.0.1", createMysterAddress("127.0.0.1:6669").toString());
        assertEquals("127.0.0.1:7000", createMysterAddress(" 127.0.0.1:7000 ").toString());
        assertThrows(UnknownHostException.class, () -> createMysterAddress(null));
        for (String input : List.of("", " ", ":7000", "127.0.0.1:", "127.0.0.1:0",
                                    "127.0.0.1:-1", "127.0.0.1:+1", "127.0.0.1:65536",
                                    "fe80::1", "[fe80::1%1]:1", "[::1]:", "::1]", "[::1",
                                    "[::1]:1:2", "[::1]:9999999999999", "1::2::3")) {
            assertThrows(UnknownHostException.class, () -> createMysterAddress(input), input);
        }
    }
}
