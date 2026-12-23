package com.myster.tracker;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.UnknownHostException;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimerTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import com.general.events.NewGenericDispatcher;
import com.general.thread.PromiseFuture;
import com.general.thread.PromiseFutures;
import com.myster.cid.ServerCid;
import com.myster.net.MysterAddress;
import com.myster.net.PeerAddressPolicy;
import com.myster.net.ServerStatsCard;
import com.myster.net.client.MysterDatagram;
import com.myster.net.client.MysterStream;
import com.myster.net.client.ParamBuilder;
import com.myster.net.server.ServerUtils;
import com.myster.threedns.ThreeDnsAddressCandidate;
import com.myster.threedns.ThreeDnsAddressCandidateSet;

import static com.myster.tracker.MysterServerImplementation.computeNodeNameFromIdentity;

/**
 * Shares server statistics by identity and tracks the resolved addresses for each server.
 * Wildcard addresses cannot identify a peer and are ignored on restoration and discovery.
 */
public class MysterServerPoolImpl implements MysterServerPool {
    private static final Logger log = Logger.getLogger(MysterServerPoolImpl.class.getName());
    private static final java.util.Timer timer = new java.util.Timer();
    private static final long SUGGESTION_COOLDOWN_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final int MAX_RECENT_SUGGESTIONS = 512;

    // MysterIPPool stores all its ips
    private static final String PREF_NODE_NAME = "Tracker.MysterIPPool";
    
    private final Map<MysterIdentity, WeakReference<MysterServerImplementation>> cache;

    // if we failed to get stats for this it ends up here so we don't keep retrying
    private final DeadIPCache deadCache = new DeadIPCache();

    private final MysterStream stream;
    private final MysterDatagram datagram;
    private final Preferences preferences;
    private final IdentityTracker identityTracker;
    private final PeerAddressPolicy policy;

    private final NewGenericDispatcher<MysterPoolListener> dispatcher = new NewGenericDispatcher<>(MysterPoolListener.class, TrackerUtils.INVOKER);

    private record Refresh(MysterAddress address, Optional<PublicKeyIdentity> expected) {}

    private final Map<Refresh, PromiseFuture<MysterServer>> outstandingServerFutures = new HashMap<>();
    private final LinkedHashMap<Refresh, Long> recentSuggestions = new LinkedHashMap<>();
    private boolean closed;
    private long sequence;

    // A late response for the former service port must not prune a newer address.
    private final Map<MysterIdentity, Long> confirmedAt = new HashMap<>();
    
    // This is so we can stop the GC for garbage collecting our weakly references stuff until the IP lists have
    // had a change to get references to things
    private final List<MysterServerImplementation> hardLinks = new ArrayList<>();
    private TimerTask task;

    public MysterServerPoolImpl(Preferences prefs, MysterStream stream, MysterDatagram datagram) {
        this(prefs, stream, datagram, PeerAddressPolicy.system());
    }

    MysterServerPoolImpl(Preferences prefs, MysterStream stream, MysterDatagram datagram, PeerAddressPolicy policy) {
        this.policy = policy;
        this.preferences = prefs.node(PREF_NODE_NAME);
        this.stream = java.util.Objects.requireNonNull(stream, "stream");
        this.datagram = java.util.Objects.requireNonNull(datagram, "datagram");
        
        log.info("Loading IPPool.....");

        cache = new HashMap<>();

        identityTracker = new IdentityTracker(address -> datagram.ping(new ParamBuilder(address)),
                                              dispatcher.fire()::serverPing,
                                              dispatcher.fire()::deadServer,
                                              policy);

        try {
            String[] dirList = preferences.childrenNames();
            for (String nodeName : dirList) {
                var serverNode = preferences.node(nodeName);

                restoreMysterServer(nodeName, serverNode);
            }
        } catch (BackingStoreException _) {
            // ignore
        }

        log.info("Loaded IPPool");
    }

    private void restoreMysterServer(String nodeName, Preferences serverNode) throws BackingStoreException {
        var addresses = MysterServerImplementation.extractAddresses(serverNode);
        var supported = addresses.stream().filter(policy::supportsRemotePeer).toList();
        if (supported.isEmpty() && !addresses.isEmpty()) {
            return;
        }

        var identity = MysterServerImplementation.extractIdentity(serverNode, nodeName, supported);

        if (identity.isEmpty() ) {
            serverNode.removeNode();
            return;
        }

        if (supported.isEmpty()) {
            return;
        }

        var server = new MysterServerImplementation(serverNode, identityTracker, identity.get());
        addToDataStructures(server);
        hardLinks.add(server);

        supported.forEach(address -> identityTracker.addIdentity(server.getIdentity(), address));
    }

    public void clearHardLinks() {
        hardLinks.clear();
    }

    public void networkChanged() {
        identityTracker.networkChanged();
    }

    public synchronized void startRefreshTimer() {
        if(task != null) {
            task.cancel();
        }

        task = new TimerTask() {
            @Override
            public void run() {
                refreshAllMysterServers();
            }
        };
        timer.schedule(task, 10000, 1000 * 60 * 10);
    }

    /** Refresh stats once per server. IdentityTracker pings each address independently. */
    void refreshAllMysterServers() {
        List<MysterAddress> addresses = new ArrayList<>();
        forEach(server -> server.getBestAddress().ifPresent(addresses::add));
        addresses.forEach(this::refreshMysterServer);
    }

    @Override
    public Optional<MysterIdentity> lookupIdentityFromName(ExternalName externalName) {
        return identityTracker.getIdentityFromExternalName(externalName);
    }

    @Override
    public Optional<PublicKey> lookupIdentityFromCid(ServerCid cid) {
        return publicKeyIdentity(cid).map(PublicKeyIdentity::getPublicKey);
    }

    private Optional<PublicKeyIdentity> publicKeyIdentity(ServerCid cid) {
        return identityTracker.getIdentityFromCid(cid)
                .filter(PublicKeyIdentity.class::isInstance)
                .map(PublicKeyIdentity.class::cast);
    }

    @Override
    public synchronized IdentityNeighborSet findClosestByCid(ServerCid target, int perSideLimit) {
        var matches = findClosest(target, perSideLimit, this::liveIdentity);
        return new IdentityNeighborSet(matches.exact(), matches.left(), matches.right());
    }

    private Optional<PublicKeyIdentity> liveIdentity(PublicKeyIdentity key) {
        return getCachedMysterServer(key)
                .filter(server -> server.isUp() && server.getUpAddresses().length > 0)
                .map(_ -> key);
    }

    @Override
    public Optional<MysterAddress> selectDiscoveryAddress(MysterIdentity identity, MysterAddress requester) {
        return identityTracker.selectDiscoveryAddress(identity, requester);
    }

    @Override
    public synchronized ThreeDnsAddressCandidateSet findClosestForDiscovery(ServerCid target, int perSideLimit,
                                                                           MysterAddress requester) {
        var matches = findClosest(target, perSideLimit, key -> referral(key, requester));
        return new ThreeDnsAddressCandidateSet(matches.exact(), matches.left(), matches.right());
    }

    private Optional<ThreeDnsAddressCandidate> referral(PublicKeyIdentity key, MysterAddress requester) {
        return getMysterIP(key).flatMap(_ -> selectDiscoveryAddress(key, requester))
                .map(address -> new ThreeDnsAddressCandidate(key, address));
    }

    private record Neighbors<T>(Optional<T> exact, List<T> left, List<T> right) {}

    /** Apply the same selection to all three groups. Only accepted neighbors count toward each side's limit. */
    private <T> Neighbors<T> findClosest(ServerCid target,
                                         int perSideLimit,
                                         Function<PublicKeyIdentity, Optional<T>> select) {
        int limit = ThreeDnsAddressCandidateSet.normalizePerSideLimit(perSideLimit);
        return new Neighbors<>(publicKeyIdentity(target).flatMap(select),
                               collectClosest(target, IdentityTracker.Direction.LEFT, limit, select),
                               collectClosest(target, IdentityTracker.Direction.RIGHT, limit, select));
    }

    private <T> List<T> collectClosest(ServerCid target,
                                       IdentityTracker.Direction direction,
                                       int limit,
                                       Function<PublicKeyIdentity, Optional<T>> select) {
        List<T> results = new ArrayList<>(limit);
        identityTracker.findClosest(target, direction, key -> {
            select.apply(key).ifPresent(results::add);
            return results.size() < limit;
        });
        return results;
    }

    @Override
    public synchronized void addPoolListener(MysterPoolListener serverListener) {
        dispatcher.addListener(serverListener);
    }

    @Override
    public void removePoolListener(MysterPoolListener serverListener) {
        throw new IllegalStateException();
    }

    @Override
    public synchronized void suggestAddress(MysterAddress address) {
        suggestAddress(address, Optional.empty());
    }

    @Override
    public synchronized void suggestAddress(MysterAddress address, PublicKeyIdentity identity) {
        suggestAddress(address, Optional.of(identity));
    }

    private void suggestAddress(MysterAddress address, Optional<PublicKeyIdentity> expectedIdentity) {
        if (closed || !policy.supportsRemotePeer(address) || deadCache.isDeadAddress(address)) {
            return;
        }

        var known = identityTracker.getIdentity(address);
        var key = expectedIdentity.or(() -> known.filter(PublicKeyIdentity.class::isInstance)
                                                  .map(PublicKeyIdentity.class::cast));
        var request = new Refresh(address, key);
        long now = System.nanoTime();
        Long last = recentSuggestions.get(request);
        if (last != null && now - last < SUGGESTION_COOLDOWN_NANOS) {
            return;
        }
        recentSuggestions.putLast(request, now);
        if (recentSuggestions.size() > MAX_RECENT_SUGGESTIONS) {
            recentSuggestions.pollFirstEntry();
        }

        if (known.isPresent() && (key.isEmpty() || identityTracker.isVerified(key.get(), address))
                && getCachedMysterServer(known.get()).isPresent()) {
            identityTracker.receivedUpNotification(address);
            return;
        }
        refresh(request);
    }

    @Override
    public synchronized PromiseFuture<MysterServer> resolveServer(MysterAddress address) {
        if (!policy.supportsRemotePeer(address)) {
            return PromiseFuture.newPromiseFutureException(
                    new IOException("Address cannot identify a remote server"));
        }

        // The pool owns the shared refresh. Each API caller owns only its request future;
        // cancelling that request must not cancel other callers or prevent the pool update.
        return PromiseFuture.newPromiseFuture(result ->
                refreshMysterServer(address).addSynchronousCallback(result::setCallResult));
    }

    @Override
    public synchronized PromiseFuture<MysterServer> resolveDirectServer(MysterAddress address) {
        if (!address.getInetAddress().isLoopbackAddress()) {
            return resolveServer(address);
        }
        if (closed || !policy.supports(address)) {
            return PromiseFuture.newPromiseFutureException(new IOException("Unavailable address " + address));
        }

        // Keep the lookup on the authenticated socket. A local connection must not
        // publish stats, follow address hints or change a tracked peer with the same key.
        return PromiseFutures.execute(() -> {
            try (var socket = stream.makeStreamConnection(new ParamBuilder(address))) {
                var peer = socket.getAuthenticatedPeerKey().map(PublicKeyIdentity::new)
                        .orElseThrow(() -> new IOException("Missing TLS peer identity"));
                var card = stream.getServerStats(socket);
                verifyIdentity(card, Optional.of(peer));
                return new DirectServer(peer, card.serviceAddress(address.getInetAddress()), card);
            }
        });
    }

    private Optional<PublicKeyIdentity> knownKey(MysterAddress address) {
        return identityTracker.getIdentity(address).filter(PublicKeyIdentity.class::isInstance)
                .map(PublicKeyIdentity.class::cast);
    }

    @Override
    public synchronized void receivedDownNotification(MysterAddress address) {
        if (!ServerUtils.isLanAddress(address.getInetAddress())) {
            return;
        }
        
        Optional<MysterIdentity> identity = identityTracker.getIdentity(address);

        if (identity.isPresent()) {
            Optional<MysterServer> cachedServer = getCachedMysterServer(identity.get());
            if (cachedServer.isPresent()) {
                // If the identity and server are known but someone is
                // suggesting the IP then maybe we should double check to see if the IP
                // is up. If it's down it might be worth a re-ping
                identityTracker.receivedDownNotification(address);
                return;
            }
        }
    }

    @Override
    public synchronized void suggestAddress(String address) {
        PromiseFutures.execute(() -> MysterAddress.createMysterAddress(address))
                .setInvoker(TrackerUtils.INVOKER) // invoker is the CALLBACK thread not the exec thread
                .addResultListener(this::suggestAddress)
                .addExceptionListener((e) -> {
                    if (e instanceof UnknownHostException) {
                        log.info("Could not add this address to the pool, unknown host: " + address);
                        return;
                    }
                    
                    e.printStackTrace();
                });
    }

    @Override
    public synchronized boolean existsInPool(MysterAddress address) {
        return identityTracker.exists(address);
    }
    

    /**
     * In order to avoid having thread problems the two functions below are used.
     * They are required because the checking the index and getting the object
     * at that index should be atomic, hence the synchronized! and the two
     * functions (for two levels of checking
     */
    @Override
    public synchronized Optional<MysterServer> getCachedMysterServer(MysterIdentity k) {
        return getMysterIP(k).map(MysterServerImplementation::getInterface);
    }
    
    @Override
    public synchronized Optional<MysterServer> getCachedMysterServer(MysterAddress address) {
        var identity = identityTracker.getIdentity(address);
        if (identity.isEmpty()) {
            return Optional.empty();
        }

        return getMysterIP(identity.get()).map(MysterServerImplementation::getInterface);
    }

    public boolean existsInPool(MysterIdentity k) {
        return (getMysterIP(k).isPresent());
    }

    PromiseFuture<MysterServer> refreshMysterServer(MysterAddress address) {
        return refresh(new Refresh(address, knownKey(address)));
    }

    private synchronized PromiseFuture<MysterServer> refresh(Refresh request) {
        if (closed || !policy.supportsRemotePeer(request.address)) {
            return PromiseFuture.newPromiseFutureException(new IOException("Unavailable address " + request.address));
        }

        var existing = outstandingServerFutures.get(request);
        if (existing != null && !existing.isDone()) {
            return existing;
        }

        long started = ++sequence;
        var resolved = exchange(request, started);
        outstandingServerFutures.put(request, resolved);
        resolved.withInvoker(TrackerUtils.INVOKER).addExceptionListener(ex -> {
            log.fine("Address not a server: " + request.address + " - " + ex.getMessage());

            synchronized (MysterServerPoolImpl.this) {
                if (request.expected.isEmpty()) {
                    deadCache.addDeadAddress(request.address);
                } else {
                    identityTracker.invalidateVerification(request.expected.get(), request.address, started);
                }
            }
        }).addFinallyListener(() -> {
            synchronized (MysterServerPoolImpl.this) {
                outstandingServerFutures.remove(request, resolved);
            }
        });
        return resolved;
    }

    /** Use the authenticated stream key for the datagram even when bootstrapping a new identity. */
    private PromiseFuture<MysterServer> exchange(Refresh request, long started) {
        var address = request.address;
        return PromiseFutures.execute(() -> {
            var params = new ParamBuilder(address);
            if (request.expected.isPresent()) {
                params = params.withExpectedServerPublicKey(request.expected.get().getPublicKey());
            }

            try (var socket = stream.makeStreamConnection(params)) {
                if (!stream.ping(socket)) {
                    throw new IOException("TCP ping failed");
                }

                var peer = socket.getAuthenticatedPeerKey().map(PublicKeyIdentity::new);
                if (request.expected.isPresent() && !request.expected.equals(peer)) {
                    throw new IOException("Unexpected TLS peer");
                }

                return peer;
            }
        }).mapAsyncInline(peer -> {
            var params = new ParamBuilder(address);
            if (peer.isPresent()) {
                params = params.withExpectedServerPublicKey(peer.get().getPublicKey());
            }

            try {
                return datagram.getBidirectionalServerStats(params)
                        .mapAsync(stats -> commit(address, peer, stats, started), TrackerUtils.INVOKER);
            } catch (RuntimeException failure) {
                return PromiseFuture.newPromiseFutureException(failure);
            }
        });
    }

    /** Apply the advertised service port without issuing a second stats request. */
    private synchronized PromiseFuture<MysterServer> commit(MysterAddress contacted,
                                                            Optional<PublicKeyIdentity> peer,
                                                            ServerStatsCard card,
                                                            long started) {
        try {
            if (closed || !policy.supportsRemotePeer(contacted)) {
                throw new IOException("Address no longer available");
            }

            verifyIdentity(card, peer);
            var service = card.serviceAddress(contacted.getInetAddress());
            MysterIdentity identity = peer.isPresent() ? peer.get() : new MysterAddressIdentity(service);
            var previous = identityTracker.getAddresses(identity);
            boolean changedPort = previous.length > 0 && Arrays.stream(previous)
                    .noneMatch(a -> a.getPort() == card.port());

            if (changedPort) {
                if (confirmedAt.getOrDefault(identity, 0L) > started) {
                    throw new IOException("Stale port change");
                }

                if (card.advertisedPort().isEmpty()) {
                    throw new IOException("Invalid advertised port cannot replace a known port");
                }
            }

            var server = serverStatsCallback(contacted, service, card, identity);
            if (peer.isPresent()) {
                var key = peer.get();
                confirmedAt.merge(key, started, Math::max);

                // A discovery listener can tell us the service port, but only that port can prove its identity.
                if (contacted.equals(service)) {
                    identityTracker.markVerified(key, contacted, started);
                }

                for (var hint : card.publicAddresses()) {
                    if (!hint.equals(service)) {
                        suggestAddress(hint, key);
                    }
                }
            }

            return PromiseFuture.newPromiseFuture(server);
        } catch (IOException | RuntimeException failure) {
            return PromiseFuture.newPromiseFutureException(failure);
        }
    }

    private static void verifyIdentity(ServerStatsCard card, Optional<PublicKeyIdentity> peer) throws IOException {
        if (!card.identity().equals(peer.map(PublicKeyIdentity::getPublicKey))) {
            throw new IOException(peer.isEmpty() ? "Cannot associate an unauthenticated server key"
                                                 : "Unexpected server stats identity");
        }
    }

    private MysterServer serverStatsCallback(MysterAddress addressIn,
                                             MysterAddress address,
                                             ServerStatsCard card,
                                             MysterIdentity identity) {
        deleteAddressBasedIdentitiesOnWrongPort(addressIn, address);

        WeakReference<MysterServerImplementation> weakReference = cache.get(identity);
        var s = weakReference != null ? weakReference.get() : null;
        if (identityTracker.existsMysterIdentity(identity) && s != null) {
            s.refreshStats(card, address);

            // this is to make unit tests work - otherwise it's all async and a pain to test
            TrackerUtils.INVOKER.invoke(() -> dispatcher.fire().serverRefresh(s.getInterface()));

            return s.getInterface();
        }

        MysterServerImplementation server =
                create(preferences.node(computeNodeNameFromIdentity(identity).toString()),
                       card,
                       identity,
                       address);

        MysterServer serverInterface = server.getInterface();
        
        dispatcher.fire().serverRefresh(serverInterface);

        return serverInterface;
    }

    private void deleteAddressBasedIdentitiesOnWrongPort(MysterAddress addressIn,
                                                         MysterAddress address) {
        if (!addressIn.equals(address)) {
            identityTracker.getIdentity(addressIn).ifPresent(addressInIdentity -> {
                identityTracker.removeIdentity(addressInIdentity, addressIn);
                
                WeakReference<MysterServerImplementation> other = cache.get(addressInIdentity);
                if (other!=null) {
                    MysterServerImplementation otherServer = other.get();
                    if (otherServer!= null) {
                        otherServer.save();
                    }
                }
            });
        }
    }
    
    /**
     * Intended to be used by unit tests since we don't tend to close myster
     * server pool impls
     * 
     * Note that unit tests don't tend to init the task thread, though.
     */
    synchronized void close() {
        closed = true;
        outstandingServerFutures.values().forEach(PromiseFuture::cancel);
        identityTracker.close();

        if (task != null) {
            task.cancel();
        }
    }

    private Optional<MysterServerImplementation> getMysterIP(MysterIdentity k) {
        var s = cache.get(k);

        if (s == null) {
            return Optional.empty();
        }

        return Optional.ofNullable(s.get());
    }

    private synchronized MysterServerImplementation create(Preferences prefs,
                                                           ServerStatsCard serverStats,
                                                           MysterIdentity identity,
                                                           MysterAddress address) {
        var server = new MysterServerImplementation(prefs, identityTracker, serverStats, identity, address);
        addToDataStructures(server);

        return server;
    }

    private void addToDataStructures(MysterServerImplementation server) {
        cache.put(server.getIdentity(), new WeakReference<MysterServerImplementation>(server));

        var identity = server.getIdentity();
        TrackerUtils.CLEANER.register(server, () -> {
            removeServer(identity);
        });
    }

    private synchronized void removeServer(MysterIdentity identity) {
        cache.remove(identity);
        confirmedAt.remove(identity);
        
        for (MysterAddress address : identityTracker.getAddresses(identity)) {
            // Once the cached server is gone, the next suggestion must be able to rediscover it.
            recentSuggestions.remove(new Refresh(address, Optional.empty()));

            if (identity instanceof PublicKeyIdentity key) {
                recentSuggestions.remove(new Refresh(address, Optional.of(key)));
            }

            identityTracker.removeIdentity(identity, address);
        }

        try {
            preferences.node(computeNodeNameFromIdentity(identity).toString()).removeNode();
        } catch (BackingStoreException _) {
            log.info("Could not delete MysterIP pref node for " + identity.toString());
        }
    }

    @Override
    public void forEach(Consumer<MysterServer> consumer) {
        synchronized (this) {
            for (WeakReference<MysterServerImplementation> weakRef : cache.values()) {
                MysterServerImplementation server = weakRef.get();
                if (server != null) {
                    consumer.accept(server.getInterface());
                }
            }
        }        
    }
}
