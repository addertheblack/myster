package com.myster.net;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.myster.cid.ServerCid;

/** Short-lived observations about our own server, shared by the stats readers and writers. */
public final class PublicAddressObservations {
    public enum Direction { REQUEST, REPLY }

    private record Report(MysterAddress destination, Direction direction, ServerCid reporter, InetAddress source) {}

    private static final int LIMIT = 64;
    private static final Duration LIFETIME = Duration.ofMinutes(30);

    private final Clock clock;
    private final PeerAddressPolicy policy;
    private final Map<Report, Instant> reports = new LinkedHashMap<>();

    private Instant mappingExpiry = Instant.MIN;
    private Optional<MysterAddress> mapping = Optional.empty();
    private long generation;

    public PublicAddressObservations() {
        this(Clock.systemUTC(), PeerAddressPolicy.system());
    }

    // Package protected for unit tests
    PublicAddressObservations(Clock clock, PeerAddressPolicy policy) {
        this.policy = policy;
        this.clock = clock;
    }

    /** Capture before sending so delayed replies cannot repopulate a changed network. */
    public synchronized long generation() {
        return generation;
    }

    /** Invalidate the previous interface, service port or gateway mapping. */
    public synchronized void reset() {
        generation++;
        mapping = Optional.empty();
        reports.clear();
    }

    /** Recheck an existing mapping without creating new mappings during network maintenance. */
    public synchronized Optional<MysterAddress> mapping() {
        return mapping;
    }

    public synchronized void mappingLost(long version) {
        if (generation == version && mapping.isPresent()) {
            clearMapping();
        }
    }

    private void clearMapping() {
        generation++;
        mapping = Optional.empty();
        reports.keySet().removeIf(r -> r.destination.getInetAddress() instanceof Inet4Address);
    }

    /** Supply only a current, same-port mapping confirmed for both TCP and UDP. */
    public synchronized void mapped(long version, MysterAddress address) {
        if (generation == version && address.getInetAddress() instanceof Inet4Address
                && policy.supports(address) && PeerAddressPolicy.isPublic(address)) {
            mappingExpiry = clock.instant().plus(LIFETIME);
            if (!mapping.equals(Optional.of(address))) {
                clearMapping();
                mapping = Optional.of(address);
            }
        }
    }

    /** Call only after authenticating the reporting peer and validating its card. */
    public synchronized void record(long version,
                                    MysterAddress destination,
                                    Direction direction,
                                    ServerCid reporter,
                                    InetAddress source) {
        if (generation != version || source == null
                || new MysterAddress(source).getInetAddress().getClass() != destination.getInetAddress().getClass()
                || !policy.supports(destination) || !PeerAddressPolicy.isPublic(destination)) {
            return;
        }

        reports.keySet().removeIf(r -> r.reporter.equals(reporter) && r.direction == direction
                && r.destination.getInetAddress().equals(destination.getInetAddress()));

        if (reports.size() == LIMIT) {
            reports.remove(reports.keySet().iterator().next());
        }

        reports.put(new Report(destination, direction, reporter, source), clock.instant());
    }

    /** Prefer UPnP, independently corroborated requests, then recent observations. Reserve room for both families. */
    public synchronized List<MysterAddress> addresses(int port) {
        Instant cutoff = clock.instant().minus(LIFETIME);
        reports.values().removeIf(time -> !time.isAfter(cutoff));

        var ranked = new LinkedHashSet<MysterAddress>();
        mapping.filter(a -> a.getPort() == port && clock.instant().isBefore(mappingExpiry))
                .filter(policy::supports).ifPresent(ranked::add);
        reports.entrySet().stream().sorted(Map.Entry.<Report, Instant>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparing((Report r) -> corroborated(r, port)).reversed())
                .map(r -> new MysterAddress(r.destination.getInetAddress(), port))
                .filter(policy::supports).filter(PeerAddressPolicy::isPublic).forEachOrdered(ranked::add);

        var result = new LinkedHashSet<MysterAddress>();
        if (!ranked.isEmpty()) {
            var first = ranked.getFirst();
            result.add(first);
            ranked.stream().filter(a -> a.getInetAddress().getClass() != first.getInetAddress().getClass())
                    .findFirst().ifPresent(result::add);
        }

        result.addAll(ranked);

        return result.stream().limit(ServerStatsCard.MAX_ADDRESSES).toList();
    }

    private boolean corroborated(Report report, int port) {
        return report.direction == Direction.REQUEST && report.destination.getPort() == port
                && reports.keySet().stream().anyMatch(other -> other.direction == Direction.REQUEST
                        && other.destination.equals(report.destination)
                        && !other.reporter.equals(report.reporter) && !other.source.equals(report.source));
    }
}
