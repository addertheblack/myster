package com.myster.net;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.myster.cid.ServerCid;
import com.myster.net.PublicAddressObservations.Direction;

class TestPublicAddressObservations {
    private final Clock clock = mock(Clock.class);
    private final PublicAddressObservations observations = new PublicAddressObservations(clock, new PeerAddressPolicy(true, true));

    @Test
    void onlyPublicIpsAreLearnedAndTemporaryPortsAreDiscarded() throws Exception {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        for (String ip : List.of("10.0.0.1", "ff02::fb", "224.0.0.251", "fd00::1", "::ffff:127.0.0.1")) {
            observe(ip, Direction.REQUEST, 1);
            observe(ip, Direction.REPLY, 2);
            observations.mapped(0, MysterAddress.createMysterAddress(ip));
        }
        assertTrue(observations.addresses(8000).isEmpty());
        observe("8.8.8.8:53001", Direction.REPLY, 1);
        assertEquals("8.8.8.8:8000", observations.addresses(8000).getFirst().toString());
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1800));
        assertTrue(observations.addresses(8000).isEmpty());
    }

    @Test
    void singleStackAndTransportFamilyLimitObservations() throws Exception {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var v6 = MysterAddress.createMysterAddress("2606::1");
        var v4 = InetAddress.ofLiteral("8.8.8.8");
        var peer = new ServerCid(new byte[ServerCid.LENGTH]);
        observations.record(0, v6, Direction.REQUEST, peer, v4);
        assertTrue(observations.addresses(8000).isEmpty());
        var ipv4Only = new PublicAddressObservations(clock, new PeerAddressPolicy(true, false));
        ipv4Only.record(0, v6, Direction.REQUEST, peer, v6.getInetAddress());
        assertTrue(ipv4Only.addresses(8000).isEmpty());
        observations.mapped(0, new MysterAddress(v4));
        observe("[2606::1]:8000", Direction.REQUEST, 2);
        assertEquals(1, observations.addresses(6669).size());
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1801));
        assertTrue(observations.addresses(6669).isEmpty());
    }

    @Test
    void independentReportsWinAndBothFamiliesSurviveTheCap() throws Exception {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        observe("8.8.8.8:8000", Direction.REQUEST, 1);
        observe("8.8.8.8:8000", Direction.REQUEST, 1);
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1));
        observe("[2606::1]:8000", Direction.REQUEST, 2);
        assertEquals("[2606::1]:8000", observations.addresses(8000).getFirst().toString());
        observe("8.8.8.8:8000", Direction.REQUEST, 3);
        for (int i = 4; i < 20; i++) {
            observe("9.9.9." + i, Direction.REPLY, i);
        }
        var result = observations.addresses(8000);
        assertEquals(8, result.size());
        assertEquals("8.8.8.8:8000", result.getFirst().toString());
        assertTrue(result.contains(MysterAddress.createMysterAddress("[2606::1]:8000")));
        var mapped = MysterAddress.createMysterAddress("1.1.1.1:8000");
        observations.mapped(0, mapped);
        observe("9.9.9.9", Direction.REPLY, 1);
        assertEquals(List.of(mapped, MysterAddress.createMysterAddress("[2606::1]:8000")),
                     observations.addresses(8000));
        observations.reset();
        observations.mapped(0, mapped);
        assertTrue(observations.addresses(8000).isEmpty());
    }

    private void observe(String address, Direction direction, int id) throws Exception {
        byte[] cid = new byte[ServerCid.LENGTH];
        cid[0] = (byte) id;
        observations.record(0, MysterAddress.createMysterAddress(address), direction,
                            new ServerCid(cid), InetAddress.ofLiteral(address.startsWith("[") ? "2607::" + id : "1.2.3." + id));
    }
}
