package com.myster.tracker;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import com.general.thread.PromiseFuture;
import com.general.util.Timer;
import com.general.util.Util;
import com.myster.cid.ServerCid;
import com.myster.net.MysterAddress;
import com.myster.net.datagram.client.PingResponse;
import com.myster.net.PeerAddressPolicy;

import static com.myster.tracker.MysterServer.DOWN;
import static com.myster.tracker.MysterServer.UNTRIED;
import static com.myster.tracker.MysterServerImplementation.computeNodeNameFromIdentity;
import static com.myster.tracker.TrackerUtils.INVOKER;

/**
 * This is responsible for tracking which internet addresses (MysterAddress) map to which server identities
 * (MysterIdentity).
 */
class IdentityTracker implements IdentityProvider {
    private static final Logger log = Logger.getLogger(IdentityTracker.class.getName());

    private static final long REFRESH_MS = 10 * 60 * 1000;

    private final Map<ExternalName, MysterIdentity> externalNameToIdentity = new HashMap<>();
    private final Map<MysterAddress, AddressState> addressStates = new HashMap<>();
    private final Map<MysterAddress, MysterIdentity> addressToIdentity = new HashMap<>();
    private final Map<InetAddress, Set<MysterAddress>> ipToServerAddresses = new HashMap<>();
    private final Map<MysterIdentity, List<MysterAddress>> identityToAddresses = new HashMap<>();
    private final NavigableMap<ServerCid, MysterIdentity> serverCidToIdentity = new TreeMap<>();

    private final Consumer<PingResponse> pingListener;
    private final Consumer<MysterIdentity> deadServerListener;

    private final Pinger pinger;
    private final PeerAddressPolicy policy;
    
    private Timer timer;

    /** Ping notifications run on the tracker invoker. Policy reads use an in-memory network snapshot. */
    IdentityTracker(Pinger pinger, Consumer<PingResponse> pingListener,
                    Consumer<MysterIdentity> deadListener, PeerAddressPolicy policy) {
        this.policy = policy;
        this.pinger = pinger;
        this.pingListener = pingListener;
        this.deadServerListener = deadListener;
    }
    
    @Override
    public synchronized boolean exists(MysterAddress address) {
        return addressStates.containsKey(address);
    }
    
    @Override
    public synchronized Set<MysterAddress> getServerAddressesForAddress(InetAddress ip) {
        if (!ipToServerAddresses.containsKey(ip)) {
            // return an immutable empty collection
            return Set.of();
        }
        
        // return immutable copy of ipToServerAddresses.get(ip)
        return Set.copyOf(ipToServerAddresses.get(ip));
    }

    @Override
    public synchronized boolean existsMysterIdentity(MysterIdentity identity) {
        var addresses = identityToAddresses.get(identity);
        if (addresses == null) {
            return false;
        }

        if (addresses.isEmpty()) {
            return false;
        }

        return true;
    }

    @Override
    public synchronized Optional<MysterIdentity> getIdentity(MysterAddress address) {
        return Optional.ofNullable(addressToIdentity.get(address));
    }
    
    @Override
    public synchronized Optional<MysterIdentity> getIdentityFromExternalName(ExternalName name) {
        return Optional.ofNullable(externalNameToIdentity.get(name));
    }
    
    @Override
    public synchronized Optional<MysterIdentity> getIdentityFromCid(ServerCid serverCid) {
        return Optional.ofNullable(serverCidToIdentity.get(serverCid));
    }

    /**
     * Produces public-key identities from closest to farthest on one side of a
     * target CID. The walk wraps around the unsigned 128-bit ring and stops
     * when all indexed candidates have been offered or the consumer returns
     * {@code false}. The exact target CID is not produced; callers that care
     * about exact matches should use {@link #getIdentityFromCid(ServerCid)}
     * separately.
     */
    synchronized void findClosest(ServerCid target, Direction direction, CandidateConsumer consumer) {
        if (serverCidToIdentity.isEmpty()) {
            return;
        }

        Entry<ServerCid, MysterIdentity> entry = neighborEntry(target, direction);

        for (int visited = 0; entry != null && visited < serverCidToIdentity.size(); visited++) {
            if (!entry.getKey().equals(target) && entry.getValue() instanceof PublicKeyIdentity candidate) {
                if (!consumer.consume(candidate)) {
                    return;
                }
            }

            entry = neighborEntry(entry.getKey(), direction);
        }
    }
    
    @Override
    public synchronized boolean isUp(MysterAddress address) {
        AddressState addressState = addressStates.get(address);
        return addressState != null && addressState.up;
    }
    
    @Override
    public synchronized int getPing(MysterAddress address) {
        AddressState addressState = addressStates.get(address);
        if(addressState == null) {
            return UNTRIED;
        }
        
        if (addressState.lastPingDurationMs == UNTRIED) {
            return UNTRIED;
        }
        
        return addressState.up ? addressState.lastPingDurationMs : DOWN;
    }
    
    @Override
    public synchronized Optional<MysterAddress> getBestAddress(MysterIdentity identity) {
        var addresses = identityToAddresses.getOrDefault(identity, List.of());
        var candidates = addresses.stream().filter(this::isUp).toList();
        if (candidates.isEmpty()) {
            // A previously usable family may be unavailable for retries.
            addresses = addresses.stream().filter(a -> !addressStates.get(a).suspended).toList();
            candidates = addresses.stream().filter(a -> !PeerAddressPolicy.isPrivate(a.getInetAddress())
                    && !a.getInetAddress().isLinkLocalAddress()).toList();
            if (candidates.isEmpty()) {
                candidates = addresses;
            }
        }
        return preferred(candidates);
    }

    private static Optional<MysterAddress> preferred(List<MysterAddress> candidates) {
        return candidates.stream().filter(a -> a.getInetAddress().isLoopbackAddress()).findFirst()
                .or(() -> candidates.stream().filter(a -> PeerAddressPolicy.isPrivate(a.getInetAddress())).findFirst())
                .or(() -> candidates.stream().findFirst());
    }

    /** A successful keyed stats exchange confirms this association. Pings only change liveness. */
    synchronized void markVerified(MysterIdentity identity, MysterAddress address, long sequence) {
        if (identity.equals(addressToIdentity.get(address))) {
            var state = addressStates.get(address);
            state.verifiedAt = Math.max(sequence, state.verifiedAt);
        }
    }

    synchronized void invalidateVerification(MysterIdentity identity, MysterAddress address, long sequence) {
        if (identity.equals(addressToIdentity.get(address))) {
            var state = addressStates.get(address);
            if (state.verifiedAt < sequence) {
                state.verifiedAt = 0;
            }
        }
    }

    synchronized boolean isVerified(MysterIdentity identity, MysterAddress address) {
        return identity.equals(addressToIdentity.get(address)) && addressStates.get(address).verifiedAt > 0;
    }

    /** Selects a live referral, preferring the observed requester family. Local retries can use getBestAddress. */
    synchronized Optional<MysterAddress> selectDiscoveryAddress(MysterIdentity identity, MysterAddress requester) {
        var source = requester.getInetAddress();
        var eligible = identityToAddresses.getOrDefault(identity, List.of()).stream()
                .filter(a -> isUp(a) && isVerified(identity, a) && policy.canShare(a, source))
                .toList();
        return preferred(eligible.stream().filter(a -> source.getClass() == a.getInetAddress().getClass()).toList())
                .or(() -> preferred(eligible));
    }

    @Override
    public synchronized MysterAddress[] getAddresses(MysterIdentity identity) {
        List<MysterAddress> addresses = identityToAddresses.get(identity);
        
        if (addresses == null) {
            return new MysterAddress[] {};
        }
        
        return addresses.toArray(MysterAddress[]::new);
    }
    
    @Override
    public synchronized void repingNow(MysterAddress address) {
        AddressState addressState = addressStates.get(address);
        if (addressState == null) {
            // this can happen due to a race condition where the address is removed
            // but it's incredibly unlikely
            log.warning("Tried to reping an address that doesn't exist: " + address);
            return;
        }


        // because of the tendency of servers to spaz out and send ping floods
        // we ignore them if it's been like 10 secs.
        // this can mean we might miss an event but meh, I prefer not to set
        // myself up to dos something.
        if (System.currentTimeMillis() - addressState.timeOfLastPing < 10000) {
            return;
        }

        // reset the time so that it will be pinged immediately
        addressState.timeOfLastPing = 0;
        refreshElementIfNeeded(address, addressState);        
    }

    /**
     * This is so that you can suggest that an address should be pinged. This
     * only works for "down" addresses. Up addresses are skipped.
     * 
     * The use case is for when you have an address that we know about, the
     * address is marked "down" but you start receiving traffic from the
     * address. Why am I receiving traffic for a "down" address? Suggest the
     * address to force a check again. This method protects against being called
     * too many times.
     * 
     * @param a
     *            to scan for down addresses to check.
     */
    public synchronized void receivedUpNotification(MysterAddress a) {
        AddressState state = addressStates.get(a);
        if (state == null || state.up) {
            return;
        }
        
        state.timeOfLastPing = 0;

        log.fine("getPublicKeyTrying suggested ping for " + a);
        refreshElementIfNeeded(a, state);
    }
    
    public synchronized void receivedDownNotification(MysterAddress a) {
        AddressState state = addressStates.get(a);
        if (state == null || !state.up) {
            return;
        }

        state.timeOfLastPing = 0;
        state.up = false;
        INVOKER.invoke(() -> pingListener.accept(new PingResponse(a, -1)));
        

        log.fine("getPublicKeyTrying suggested ping for " + a);
        refreshElementIfNeeded(a, state);
    }

    /**
     * Associates the key with the address and vice versa
     */
    @Override
    public synchronized void addIdentity(MysterIdentity key, MysterAddress address) {
        if (!policy.supports(address)) {
            return;
        }

        if (timer == null) {
            resetTimer();
        }

        if (addressToIdentity.containsKey(address)) {
            if (addressToIdentity.get(address).equals(key)) {
                return;
            }

            removeIdentity(addressToIdentity.get(address), address);
        }
        
        ipToServerAddresses.putIfAbsent(address.getInetAddress(), new HashSet<MysterAddress>());
        ipToServerAddresses.get(address.getInetAddress()).add(address);
        addressToIdentity.put(address, key);
        externalNameToIdentity.put(computeNodeNameFromIdentity(key), key);
        computeServerCidFromIdentity(key).ifPresent(k -> serverCidToIdentity.put(k, key));

        if (!identityToAddresses.containsKey(key)) {
            identityToAddresses.put(key, new ArrayList<>());
        }
        
        List<MysterAddress> addresses = identityToAddresses.get(key);

        if (addresses.contains(address)) {
            log.warning("address was already in the data MysterAddressTracker but it shouldn't be at this point "
                    + address);
        } else {
            addresses.add(address);
        }

        if (addressStates.containsKey(address)) {
            log.warning("address was already in the data MysterAddressTracker but it shouldn't be at this point "
                    + address);
            return;
        }

        AddressState addressState = new AddressState();
        addressStates.put(address, addressState);

        refreshElementIfNeeded(address, addressState);
    }
    
    private static Optional<ServerCid> computeServerCidFromIdentity(MysterIdentity key) {
        if (key instanceof PublicKeyIdentity pki) {
            return Optional.of(ServerCid.fromPublicKey(pki.getPublicKey()));
        }
        
        return Optional.empty();
    }

    private void resetTimer() {
        if (timer != null) {
            timer.cancelTimer();
        }
        
        timer = new Timer(() -> INVOKER.invoke(IdentityTracker.this::update), REFRESH_MS);
    }

    @Override
    public synchronized void removeIdentity(MysterIdentity key, MysterAddress address) {
        if (addressToIdentity.containsKey(address)) {
            if (addressToIdentity.get(address).equals(key)) {
                addressToIdentity.remove(address);
                addressStates.remove(address);
            }
        }
        
        ipToServerAddresses.putIfAbsent(address.getInetAddress(), new HashSet<MysterAddress>());
        ipToServerAddresses.get(address.getInetAddress()).remove(address);

        if (identityToAddresses.containsKey(key)) {
            List<MysterAddress> addresses = identityToAddresses.get(key);

            addresses.remove(address);
            
            if(addresses.isEmpty()) {
                externalNameToIdentity.remove(computeNodeNameFromIdentity(key));
                computeServerCidFromIdentity(key).ifPresent(k -> serverCidToIdentity.remove(k, key));
                identityToAddresses.remove(key);

                var l = deadServerListener;
                if (l != null) {
                    INVOKER.invoke(() -> l.accept(key));
                }
            }
        }
    }
    
    /** Keep known associations for recovery when a local interface goes away. */
    synchronized void networkChanged() {
        addressStates.forEach((address, state) -> {
            boolean suspended = !policy.supports(address);
            if (state.suspended == suspended) {
                return;
            }

            state.suspended = suspended;

            if (suspended) {
                receivedDownNotification(address);
            } else {
                receivedUpNotification(address);
            }
        });
    }

    private synchronized void update() {
        if (!INVOKER.isInvokerThread()) {
            throw new IllegalStateException("Should be called on the invoker thread");
        }
        
        for (Entry<MysterAddress, AddressState> entry : addressStates.entrySet()) {
            var address = entry.getKey();
            var addressState = entry.getValue();
            
            refreshElementIfNeeded(address, addressState);
        }

        resetTimer();
    }

    private void refreshElementIfNeeded(MysterAddress address, AddressState addressState) {
        if (addressState.suspended || REFRESH_MS > System.currentTimeMillis() - addressState.timeOfLastPing) {
            return;
        }
        
        addressState.pingProcess.ifPresent(PromiseFuture::cancel);

        var ping = pinger.ping(address).clearInvoker().setInvoker(INVOKER);
        addressState.pingProcess = Optional.of(ping);
        ping.addStandardExceptionHandler().addResultListener(e -> {
            synchronized (IdentityTracker.this) {
                if (addressState.suspended || addressState.pingProcess.orElse(null) != ping
                        || addressStates.get(address) != addressState) {
                    return;
                }
                updateState(addressState, e);
            }
            pingListener.accept(e);
        });

        addressState.timeOfLastPing = System.currentTimeMillis();
    }

    // Package protected for unit test
    void waitForPing(MysterAddress address) throws InterruptedException {
        synchronized (this) {
            AddressState addressState = addressStates.get(address);

            addressState.pingProcess.ifPresent(f -> Util.callAndWaitNoThrows(f::get));
        }
        
        INVOKER.waitForThread();
    }

    private void updateState(AddressState addressState, PingResponse pingResponse) {
        addressState.lastPingDurationMs = pingResponse.isTimeout() ? DOWN : pingResponse.pingTimeMs();
        addressState.up = !pingResponse.isTimeout();
    }
    
    @Override
    public synchronized void cleanUpOldAddresses(MysterIdentity key) {
        if (!Thread.holdsLock(IdentityTracker.this)) {
            throw new IllegalStateException("Must hold lock");
        }
        
        List<MysterAddress> addresses = identityToAddresses.get(key);
        if (addresses == null) {
            return; // that's weird but possible
        }
        
        record Group(boolean ipv6, boolean local) {}
        addresses.stream().filter(a -> !a.getInetAddress().isLoopbackAddress())
                .collect(Collectors.groupingBy(a -> new Group(a.getInetAddress() instanceof java.net.Inet6Address,
                        PeerAddressPolicy.isPrivate(a.getInetAddress()) || a.getInetAddress().isLinkLocalAddress())))
                .values().forEach(group -> deleteDownAddresses(key, group));
    }

    private void deleteDownAddresses(MysterIdentity key, List<MysterAddress> lanAddresses) {
        List<MysterAddress> upAddresses =  lanAddresses.stream().filter(a -> {
            AddressState state = addressStates.get(a);
            if (state == null) {
                return false;
            }
            
            return state.up;
        }).toList();
        
        if (upAddresses.isEmpty()) {
            return;
        }
        
        List<MysterAddress> downAddresses =  lanAddresses.stream().filter(a -> {
            AddressState state = addressStates.get(a);
            if (state == null) {
                return false;
            }
            
            if (state.lastPingDurationMs == UNTRIED) {
                return false;
            }
            
            return !state.up;
        }).toList();
        
        for (MysterAddress a: downAddresses) {
            removeIdentity(key, a);
        }
    }
    
     
    private static class AddressState {
        public long timeOfLastPing = 0;
        public int lastPingDurationMs = UNTRIED;
        public boolean up = false;
        private boolean suspended;
        private long verifiedAt; // Pool refresh sequence, zero until verified.
        public Optional<PromiseFuture<PingResponse>> pingProcess = Optional.empty();
    }
    
    public interface Pinger {
        public PromiseFuture<PingResponse> ping(MysterAddress address);
    }

    public synchronized void close() {
        if (timer != null) {
            timer.cancelTimer();
        }
    }

    private Entry<ServerCid, MysterIdentity> neighborEntry(ServerCid target, Direction direction) {
        return switch (direction) {
            case LEFT -> {
                Entry<ServerCid, MysterIdentity> entry = serverCidToIdentity.lowerEntry(target);
                yield entry != null ? entry : serverCidToIdentity.lastEntry();
            }
            case RIGHT -> {
                Entry<ServerCid, MysterIdentity> entry = serverCidToIdentity.higherEntry(target);
                yield entry != null ? entry : serverCidToIdentity.firstEntry();
            }
        };
    }

    enum Direction {
        LEFT,
        RIGHT
    }

    @FunctionalInterface
    interface CandidateConsumer {
        boolean consume(PublicKeyIdentity candidate);
    }
}
