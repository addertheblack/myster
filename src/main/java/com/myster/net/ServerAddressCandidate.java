package com.myster.net;

import java.util.Optional;

/**
 * A normalized numeric address or multi-label DNS name recognized in the picker.
 * Parsing never starts a lookup. Single words and unrecognized input remain search text.
 */
public record ServerAddressCandidate(String host, int port) {
    public ServerAddressCandidate {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Host cannot be blank");
        }
        if (!MysterAddressStringParser.isPortValid(port)) {
            throw new IllegalArgumentException("Port is out of range");
        }
    }

    /**
     * Recognizes complete address input, including bracketed IPv6 with a port.
     * Wildcards cannot identify a remote server and link-local IPv6 needs an interface.
     */
    public static Optional<ServerAddressCandidate> parse(String text) {
        return MysterAddressStringParser.parse(text)
                .filter(parsed -> !parsed.isWildcard() && !parsed.isLinkLocalIpv6())
                .map(parsed -> new ServerAddressCandidate(parsed.host(), parsed.port()))
                .filter(candidate -> !candidate.host.endsWith(".")
                        && (candidate.host.contains(".") || candidate.host.contains(":")));
    }

    /** Returns unambiguous text for {@link MysterAddress#createMysterAddress(String)}. */
    public String addressText() {
        return MysterAddressStringParser.format(host, port);
    }

    /** Equivalent literal spellings and explicit default ports share a lookup key. */
    public String lookupKey() {
        return addressText();
    }
}
