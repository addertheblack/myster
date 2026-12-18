/*
 * 
 * Title: Myster Open Source Author: Andrew Trumper Description: Generic Myster
 * Code
 * 
 * This code is under GPL
 * 
 * Copyright Andrew Trumper 2002-2004
 */

package com.myster.net;

import javax.swing.SwingUtilities;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * A resolved server IP and port. Equality and hashing use the numeric address and
 * port, independent of the spelling or hostname used to obtain them. IPv4-mapped
 * IPv6 addresses share the corresponding IPv4 key.
 */
public class MysterAddress {
    private static final byte[] MAPPED_PREFIX = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1 };

    /** Myster service port used when address text omits an explicit port. */
    public static final int DEFAULT_PORT = 6669;

    private final InetAddress fullAddress;
    private final int port;

    /**
     * Parses an IP literal or resolves a hostname, with an optional port from 1 to 65535.
     * Bare IPv6 uses the default port. For a custom port use e.g. [2001:db8::1]:7000.
     * IP literals need no DNS. Resolve hostnames off the Swing event thread.
     *
     * @throws UnknownHostException if the input is malformed, the IPv6 address needs
     *         interface scope, or a hostname is supplied on the event thread or fails to resolve
     * @see MysterAddressStringParser#parse(String)
     */
    public static MysterAddress createMysterAddress(String text) throws UnknownHostException {
        var parsed = MysterAddressStringParser.parse(text)
                .orElseThrow(() -> new UnknownHostException("Invalid Myster address: " + text));

        InetAddress address = parsed.resolve();
        if (address instanceof Inet6Address && address.isLinkLocalAddress()) {
            throw new UnknownHostException("IPv6 link-local address requires an interface: " + text);
        }

        return new MysterAddress(address, parsed.port());
    }

    /** Uses the default Myster service port. */
    public MysterAddress(InetAddress address) {
        this(address, DEFAULT_PORT);
    }

    /**
     * Constructs an address from an already resolved IP and port without performing DNS.
     *
     * @throws IllegalArgumentException if the port exceeds 65535
     */
    public MysterAddress(InetAddress address, int port) {
        if (port > 0xFFFF) {
            throw new IllegalArgumentException("Port is out of range -> " + port);
        }

        fullAddress = normalize(address);
        this.port = port;
    }

    private static InetAddress normalize(InetAddress address) {
        if (address instanceof Inet6Address ipv6) {
            byte[] bytes = ipv6.getAddress();

            if (Arrays.equals(bytes, 0, MAPPED_PREFIX.length, MAPPED_PREFIX, 0, MAPPED_PREFIX.length)) {
                // The last four bytes of a mapped address are the IPv4 octets.
                String literal = Byte.toUnsignedInt(bytes[12]) + "."
                        + Byte.toUnsignedInt(bytes[13]) + "."
                        + Byte.toUnsignedInt(bytes[14]) + "."
                        + Byte.toUnsignedInt(bytes[15]);
                return Inet4Address.ofLiteral(literal);
            }
        }

        return address;
    }

    /** Canonical numeric IP with no brackets or port. */
    public String getIP() {
        return MysterAddressStringParser.numericIp(fullAddress);
    }

    public InetAddress getInetAddress() {
        return fullAddress;
    }

    public int getPort() {
        return port;
    }

    /** Copyable numeric address including the port, even when it is the default. */
    public String toStringWithPort() {
        return MysterAddressStringParser.formatWithPort(getIP(), port);
    }

    /** Canonical saved and wire text. Omit port 6669 and bracket IPv6 when a port is present. */
    @Override
    public String toString() {
        return MysterAddressStringParser.format(getIP(), port);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MysterAddress address
                && port == address.port && fullAddress.equals(address.fullAddress);
    }

    @Override
    public int hashCode() {
        return fullAddress.hashCode() ^ port;
    }
}
