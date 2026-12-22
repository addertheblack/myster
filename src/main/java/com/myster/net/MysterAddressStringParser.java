package com.myster.net;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Parses and formats Myster address strings without DNS. The returned
 * {@link UnresolvedMysterAddress} holds the host and port for a later lookup.
 */
public final class MysterAddressStringParser {
    private static final int MAX_PORT = 65_535;
    private static final Pattern DNS_LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");
    private static final Pattern IPV4_PADDING = Pattern.compile("\\b0+(?=[0-9])");
    private static final Pattern OVERLONG_GROUP = Pattern.compile("[a-fA-F0-9]{5}");

    private MysterAddressStringParser() {}

    /** Returns whether the port is in the range 1–65535 for a Myster service address. */
    public static boolean isPortValid(int port) {
        return port >= 1 && port <= MAX_PORT;
    }

    /**
     * Accepts a DNS name, dotted IPv4 or IPv6 literal with an optional decimal port
     * from 1 to 65535. An unbracketed IPv6 literal always includes the entire host
     * and uses the default port. An explicit IPv6 port requires brackets.
     *
     * Link-local IPv6 literals are valid syntax. Callers decide whether they can use them.
     *
     * @return empty for missing or malformed input or an unsupported zone suffix
     */
    public static Optional<UnresolvedMysterAddress> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }

        String input = text.strip();
        if (input.isEmpty() || input.contains("%") || input.chars().anyMatch(Character::isWhitespace)) {
            return Optional.empty();
        }

        String host = input;
        int port = MysterAddress.DEFAULT_PORT;
        if (input.startsWith("[")) {
            int end = input.indexOf(']');
            if (end < 0) {
                return Optional.empty();
            }
            host = input.substring(1, end);
            if (!host.contains(":")) {
                return Optional.empty();
            }
            if (end + 1 < input.length()) {
                if (input.charAt(end + 1) != ':') {
                    return Optional.empty();
                }
                port = parsePort(input.substring(end + 2));
            }
        } else {
            int colon = input.indexOf(':');
            if (colon >= 0 && colon == input.lastIndexOf(':')) {
                host = input.substring(0, colon);
                port = parsePort(input.substring(colon + 1));
            }
        }

        if (!isPortValid(port) || host.isEmpty() || host.contains("[") || host.contains("]")) {
            return Optional.empty();
        }

        if (host.contains(":")) {
            return parseLiteral(host, port);
        }
        if (host.chars().allMatch(c -> c == '.' || isDigit(c))) {
            // Preserve the picker's decimal treatment of zero-padded IPv4 octets.
            String ipv4 = IPV4_PADDING.matcher(host).replaceAll("");
            return IPV4.matcher(ipv4).matches() ? parseLiteral(ipv4, port) : Optional.empty();
        }

        String name = host.toLowerCase(Locale.ROOT);
        String labels = name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
        if (labels.length() > 253) {
            return Optional.empty();
        }
        for (String label : labels.split("\\.", -1)) {
            if (!DNS_LABEL.matcher(label).matches()) {
                return Optional.empty();
            }
        }
        return Optional.of(new UnresolvedMysterAddress(name, port));
    }

    /** Reads a numeric address with an optional port without DNS. */
    public static Optional<MysterAddress> parseNumeric(String text) {
        return parse(text).flatMap(UnresolvedMysterAddress::literalAddress);
    }

    /** Parses a bare numeric IP and a separate port. Names, brackets, zones and embedded ports are invalid. */
    public static Optional<MysterAddress> parseIp(String ip, int port) {
        if (ip == null || !isPortValid(port) || ip.contains("%") || ip.contains("[") || ip.contains("]")
                || (!ip.contains(":") && !IPV4.matcher(ip).matches())) {
            return Optional.empty();
        }

        return parseLiteral(ip, port).flatMap(UnresolvedMysterAddress::literalAddress);
    }

    private static Optional<UnresolvedMysterAddress> parseLiteral(String host, int port) {
        // JDK 26 accepts overlong zero-padded IPv6 groups such as 00001.
        int colon = host.lastIndexOf(':');
        if (colon >= 0) {
            if (OVERLONG_GROUP.matcher(host).find()) {
                return Optional.empty();
            }
            if (host.contains(".") && !IPV4.matcher(host.substring(colon + 1)).matches()) {
                return Optional.empty();
            }
        }

        try {
            return Optional.of(new UnresolvedMysterAddress(InetAddress.ofLiteral(host), port));
        } catch (IllegalArgumentException invalidLiteral) {
            return Optional.empty();
        }
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private static int parsePort(String text) {
        int value = 0;
        for (int i = 0; i < text.length(); i++) {
            char digit = text.charAt(i);
            if (!isDigit(digit)) {
                return -1;
            }
            value = value * 10 + (digit - '0');
            if (value > MAX_PORT) {
                return -1;
            }
        }
        return value;
    }

    /** Combines an already normalized, unbracketed host and port, omitting the default port. */
    public static String format(String host, int port) {
        return port == MysterAddress.DEFAULT_PORT ? host : formatWithPort(host, port);
    }

    static String formatWithPort(String host, int port) {
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
    }

    static String numericIp(InetAddress address) {
        if (!(address instanceof Inet6Address ipv6)) {
            return address.getHostAddress();
        }

        byte[] bytes = ipv6.getAddress();
        int[] groups = new int[8];
        int bestStart = -1;
        int bestLength = 1;
        int run = 0;
        for (int i = 0; i < groups.length; i++) {
            groups[i] = (bytes[2 * i] & 0xff) << 8 | (bytes[2 * i + 1] & 0xff);
            run = groups[i] == 0 ? run + 1 : 0;
            // RFC 5952 compresses the first longest run, and never a single group.
            if (run > bestLength) {
                bestLength = run;
                bestStart = i + 1 - run;
            }
        }

        StringBuilder result = new StringBuilder();
        for (int i = 0; i < groups.length; i++) {
            if (i == bestStart) {
                result.append("::");
                i += bestLength - 1;
            } else {
                if (i > 0 && result.charAt(result.length() - 1) != ':') {
                    result.append(':');
                }
                result.append(Integer.toHexString(groups[i]));
            }
        }
        if (ipv6.isLinkLocalAddress()) {
            if (ipv6.getScopedInterface() != null) {
                result.append('%').append(ipv6.getScopedInterface().getName());
            } else if (ipv6.getScopeId() != 0) {
                result.append('%').append(ipv6.getScopeId());
            }
        }
        return result.toString();
    }
}
