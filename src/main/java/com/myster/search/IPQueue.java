package com.myster.search;

import java.util.HashSet;
import java.util.LinkedList;
import java.util.Set;

import com.myster.net.MysterAddress;
import com.myster.net.PeerAddressPolicy;

public class IPQueue {
    private final Set<MysterAddress> set = new HashSet<>();
    private final LinkedList<MysterAddress> list = new LinkedList<>();
    private int itemsProcessed = 0;
    private final PeerAddressPolicy policy;

    public IPQueue() {
        this(PeerAddressPolicy.system());
    }

    IPQueue(PeerAddressPolicy policy) {
        this.policy = policy;
    }

    /** Returns true only for the first admission of a supported address during this crawl. */
    public synchronized boolean addIP(MysterAddress m) {
        if (!policy.supports(m) || !set.add(m)) {
            return false;
        }

        list.add(m);

        return true;
    }

    /**
     * @return the next item from the queue. Returns null if the queue is empty.
     */
    public synchronized MysterAddress getNextIP() {
        if (list.isEmpty()) {
            return null;
        }
        
        itemsProcessed++;
        return list.removeFirst();
    }

    /**
     * @return The number of items processed.
     */
    public synchronized int getNumberOfItemsProcessed() {
        return itemsProcessed;
    }
}
