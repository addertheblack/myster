package com.myster.threedns;

import com.myster.cid.ServerCid;

/** Supplies an immutable snapshot of live 3DNS candidates supported by the local network. */
@FunctionalInterface
interface ThreeDnsSeedProvider {
    ThreeDnsAddressCandidateSet candidatesFor(ServerCid target, int perSideLimit);
}
