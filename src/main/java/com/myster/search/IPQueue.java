package com.myster.search;

import java.util.HashSet;
import java.util.LinkedList;
import java.util.Set;

import com.myster.net.MysterAddress;

public class IPQueue {
    private final Set<MysterAddress> set = new HashSet<>();
    private final LinkedList<MysterAddress> list = new LinkedList<>();
    private int itemsProcessed = 0;

    /** Queue each peer at most once per crawl. Wildcard addresses cannot identify a peer. */
    public synchronized void addIP(MysterAddress m) {
        if (m.getInetAddress().isAnyLocalAddress() || !set.add(m)) {
            return;
        }
        list.add(m);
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
