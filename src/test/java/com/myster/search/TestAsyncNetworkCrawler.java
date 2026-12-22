package com.myster.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.general.thread.AsyncTaskTracker;
import com.general.thread.Invoker;
import com.general.thread.PromiseFuture;
import com.myster.net.MysterAddress;
import com.myster.net.PeerAddressPolicy;
import com.myster.net.client.MysterDatagram;
import com.myster.net.client.MysterProtocol;
import com.myster.type.MysterType;

class TestAsyncNetworkCrawler {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void suggestsEveryResolvedAddressButCrawlsOnlySupportedPeers(boolean ipv4) throws Exception {
        var invoker = Invoker.newVThreadInvoker();
        var protocol = mock(MysterProtocol.class);
        var datagram = mock(MysterDatagram.class);
        when(protocol.getDatagram()).thenReturn(datagram);
        var type = new MysterType(new byte[16]);
        var queue = new IPQueue(new PeerAddressPolicy(ipv4, !ipv4));
        var seed = MysterAddress.createMysterAddress(ipv4 ? "8.8.8.1" : "2606::1");
        queue.addIP(seed);
        var unsupported = ipv4 ? "2606::2" : "8.8.8.2";
        var one = ipv4 ? "8.8.8.3" : "2606::3";
        var two = ipv4 ? "8.8.8.4" : "2606::4";
        when(datagram.getTopServers(any(), eq(type))).thenAnswer(inv -> PromiseFuture.newPromiseFuture(
                inv.<com.myster.net.client.ParamBuilder>getArgument(0).getAddress().orElseThrow().equals(seed)
                        ? new String[] {one, unsupported, "[bad]:0", two} : new String[] {unsupported}));
        var suggested = new ArrayList<MysterAddress>();
        var searched = new ArrayList<MysterAddress>();
        try {
            PromiseFuture<Void> result = PromiseFuture.newPromiseFuture(context -> invoker.invoke(() -> {
                var tasks = AsyncTaskTracker.create(context, invoker);
                tasks.setDoneListener(t -> t.setResult(null));
                AsyncNetworkCrawler.startWork(Logger.getAnonymousLogger(), protocol, (address, _) -> {
                    searched.add(address);
                    return PromiseFuture.newPromiseFuture(true);
                }, type, queue, suggested::add, tasks);
            }));
            result.get(5, TimeUnit.SECONDS);
            var first = MysterAddress.createMysterAddress(one);
            var second = MysterAddress.createMysterAddress(two);
            assertEquals(3, searched.size());
            assertTrue(searched.containsAll(List.of(seed, first, second)));

            // The seed and both visited peers suggest the same unsupported address.
            assertEquals(5, suggested.size());
            assertTrue(suggested.containsAll(List.of(first, second)));
            assertEquals(3, Collections.frequency(suggested, MysterAddress.createMysterAddress(unsupported)));
        } finally {
            invoker.shutdown();
        }
    }
}
