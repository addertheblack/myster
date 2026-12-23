/* 

 Title:			Myster Open Source
 Author:			Andrew Trumper
 Description:	Generic Myster Code
 
 This code is under GPL

 Copyright Andrew Trumper 2000-2001
 */

package com.myster.tracker;

import java.security.PublicKey;
import java.util.Optional;
import java.util.function.Consumer;

import com.general.thread.PromiseFuture;
import com.myster.cid.ServerCid;
import com.myster.net.MysterAddress;
import com.myster.threedns.ThreeDnsAddressCandidateSet;

/**
 * This class exists to make sure that if a server is listed under many
 * categories (ie it's a good MPG3 server as well as being just excellent in
 * ROMS) that no additional Memory is wasted listing the server TWICE.. It also
 * cuts down on the number of pings a very good server receives.
 * The pool ignores loopback suggestions and saved loopback addresses.
 * Only direct connections may contact a loopback server.
 */
public interface MysterServerPool {
    /**
     * ONLY UNIT TESTS!
     */
    void suggestAddress(String address);

    Optional<MysterIdentity> lookupIdentityFromName(ExternalName externalName);

    /**
     * Looks up the RSA public key for a server identified by its {@link ServerCid}.
     *
     * <p>Returns {@code Optional<PublicKey>} — not {@code Optional<MysterIdentity>} — because
     * only servers with a {@link PublicKeyIdentity} have a {@code ServerCid} in the first place.
     * To obtain a {@link MysterIdentity} for use with
     * {@link #getCachedMysterServer(MysterIdentity)}, wrap the result:
     * <pre>
     *   pool.lookupIdentityFromCid(cid)
     *       .map(PublicKeyIdentity::new)
     *       .flatMap(pool::getCachedMysterServer)
     *       .map(MysterServer::getServerName);
     * </pre>
     *
     * @param cid the 128-bit truncated SHA-256 identity hash of the server's RSA public key
     * @return the server's RSA public key, or empty if not found in the pool
     */
    Optional<PublicKey> lookupIdentityFromCid(ServerCid cid);

    /** Returns one verified, live address visible to the observed requester. */
    Optional<MysterAddress> selectDiscoveryAddress(MysterIdentity identity, MysterAddress requester);

    /** Applies referral eligibility while walking each side of the ring, before counting results. */
    ThreeDnsAddressCandidateSet findClosestForDiscovery(ServerCid target, int perSideLimit, MysterAddress requester);

    /**
     * Finds currently usable public-key identities nearest to a CID. The exact
     * result is present only when the target CID maps to an up server. Left
     * results are predecessor-side candidates and right results are
     * successor-side candidates. Sparse sides return fewer entries than
     * requested.
     *
     * @param target target CID in the unsigned 128-bit ring
     * @param perSideLimit requested maximum number of left and right
     *        candidates; non-positive values use the pool default
     */
    IdentityNeighborSet findClosestByCid(ServerCid target, int perSideLimit);

    /**
     * @return The MysterServer for this address assuming it's already in the cache. Empty Optional otherwise.
     */
    Optional<MysterServer> getCachedMysterServer(MysterIdentity identity);

    Optional<MysterServer> getCachedMysterServer(MysterAddress address);

    /**
     * @return true if the MysterServer is in the cache, false otherwise. Danger of race condition
     * between the check and the call to {@link MysterServerPool#getCachedMysterServer(MysterAddress)}
     */
    boolean existsInPool(MysterIdentity identity);

    /**
     * @return true if the MysterServer is in the cache, false otherwise. Danger of race condition
     * between the check and the call to {@link MysterServerPool#getCachedMysterServer(MysterAddress)}
     */
    boolean existsInPool(MysterAddress address);

    /**
     * When a new MysterServer is discovered the MysterServerPool is so excited it
     * has to tell anyone who will listen
     *
     * @param listener when a new server has just been discovered
     */
    void addPoolListener(MysterPoolListener listener);

    void removePoolListener(MysterPoolListener listener);

    /**
     * Only useful when {@link MysterTypeServerList} are loading. There's a brief time when the {@link MysterServerPool}
     * has been loaded but no MysterTypeServerList have been loaded. In order to stop everything from being GCed we
     * keep a hard link to EVERYTHING initially. Call this when MysterTypeServerLists are done loading.
     */
    void clearHardLinks();

    /**
     * Iterate through all known servers
     */
    void forEach(Consumer<MysterServer> consumer);

    /**
     * Checks an address for a user-initiated lookup (including cache misses in a type-scoped crawl)
     * and completes with the exact server inserted or
     * refreshed in this pool. Concurrent requests for the same address and expected key share in-flight work,
     * but each call returns an independently cancellable future. Cancelling one request does
     * not cancel other requests or the pool-owned refresh, which may still update pool state.
     * Unlike passive suggestions, an explicit request retries addresses in the dead-address
     * cache. Keyed stats must match the authenticated TCP peer. Failures complete the
     * future exceptionally and remain eligible for a later explicit retry.
     *
     * @param address resolved address explicitly requested by the user
     * @return caller-owned future for the pool-owned refreshed server
     */
    PromiseFuture<MysterServer> resolveServer(MysterAddress address);

    /**
     * Resolves a direct connection requested by the user. A loopback result is local to
     * the caller and never enters the tracker. Discovery and crawls use {@link #resolveServer}.
     */
    default PromiseFuture<MysterServer> resolveDirectServer(MysterAddress address) {
        return resolveServer(address);
    }

    /**
     * Suggests a supported address without an explicit identity. Both overloads
     * consult the dead-address cache and suppress repeated suggestions for one minute.
     *
     * @param address to check
     * @deprecated use {@link #suggestAddress(MysterAddress, PublicKeyIdentity)}
     */
    @Deprecated
    void suggestAddress(MysterAddress address);

    /**
     * Suggests a LAN or public address under the expected identity. A check uses the
     * supplied IP and port once. Repeated suggestions for the same address and key
     * observe a one-minute cooldown. Explicit resolution bypasses this cooldown.
     *
     * @param address advertised server address
     * @param identity public-key identity, and therefore derived CID, claimed
     *        for that address
     */
    void suggestAddress(MysterAddress address, PublicKeyIdentity identity);

    void receivedDownNotification(MysterAddress address);
}
