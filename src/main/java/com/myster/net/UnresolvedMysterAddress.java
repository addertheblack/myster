package com.myster.net;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.Optional;

import javax.swing.SwingUtilities;

/**
 * A host and port parsed by {@link MysterAddressStringParser}. A numeric host already
 * has its address bytes. A hostname still needs a DNS lookup before use.
 */
public final class UnresolvedMysterAddress {
    private final String name;
    private final InetAddress literal;
    private final int port;

    UnresolvedMysterAddress(String name, int port) {
        this.name = Objects.requireNonNull(name);
        this.literal = null;
        this.port = port;
    }

    UnresolvedMysterAddress(InetAddress literal, int port) {
        this.name = null;
        this.literal = Objects.requireNonNull(literal);
        this.port = port;
    }

    /** The unbracketed canonical numeric address or lowercase name before DNS resolution. */
    public String host() {
        return literal == null ? name : MysterAddressStringParser.numericIp(literal);
    }

    public int port() {
        return port;
    }

    Optional<MysterAddress> literalAddress() {
        return Optional.ofNullable(literal).map(ip -> new MysterAddress(ip, port));
    }

    /** True for either family's wildcard literal, which cannot identify a peer. */
    public boolean isWildcard() {
        return literal != null && literal.isAnyLocalAddress();
    }

    boolean isLinkLocalIpv6() {
        return literal instanceof Inet6Address && literal.isLinkLocalAddress();
    }

    /**
     * Returns a parsed IP immediately. DNS can block Swing for the duration of a
     * lookup, so only a background thread may resolve a hostname.
     *
     * @throws UnknownHostException if a hostname is supplied on the event thread
     *         or the name cannot be resolved
     */
    InetAddress resolve() throws UnknownHostException {
        if (literal != null) {
            return literal;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            throw new UnknownHostException("Cannot resolve Myster address on the event thread: " + name);
        }
        return InetAddress.getByName(name);
    }
}
