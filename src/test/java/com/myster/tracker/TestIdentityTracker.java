package com.myster.tracker;

import java.io.File;
import java.io.IOException;
import java.net.UnknownHostException;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import com.general.thread.AsyncContext;
import com.general.thread.PromiseFuture;
import com.myster.cid.ServerCid;
import com.myster.identity.Identity;
import com.myster.net.MysterAddress;
import com.myster.net.PeerAddressPolicy;
import com.myster.net.datagram.client.PingResponse;
import com.myster.tracker.IdentityTracker.Pinger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static com.myster.cid.ServerCid.fromPublicKey;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TestIdentityTracker {
    @Nested
    class TestOnlinePinger {
        private IdentityTracker identityTracker;
        private Pinger mockPinger;
        private MysterAddress testAddress;
        private MysterIdentity testIdentity;
        
        private static MysterIdentity mysterIdentity;

        @BeforeAll
        public static void setUpAll() throws IOException {
            PublicKey publicKey = createTestPublicKey();
            mysterIdentity = new PublicKeyIdentity(publicKey);
        }
        
        @BeforeEach
        public void setUp() throws UnknownHostException {
            mockPinger = (a) -> {
                return PromiseFuture
                        .<PingResponse> newPromiseFuture(c -> c.setResult(new PingResponse(a, 1)))
                        .setInvoker(TrackerUtils.INVOKER);
            };
            identityTracker = new IdentityTracker(mockPinger, (_) -> {}, (_)->{}, new PeerAddressPolicy(true, true));
            testAddress = MysterAddress.createMysterAddress("127.0.0.1");
            testIdentity = new MysterAddressIdentity(MysterAddress.createMysterAddress("127.0.0.1"));
        }

        @Test
        void unsupportedAddressesNeverEnterTheTracker() throws Exception {
            var tracker = new IdentityTracker(a -> fail("Unexpected ping to " + a), _ -> {}, _ -> {},
                                              new PeerAddressPolicy(true, false));
            for (var literal : List.of("2606:4700::1", "0.0.0.0", "224.0.0.1")) {
                var address = MysterAddress.createMysterAddress(literal);
                tracker.addIdentity(mysterIdentity, address);
                assertFalse(tracker.exists(address));
                assertTrue(tracker.getIdentity(address).isEmpty());
                assertTrue(tracker.getServerAddressesForAddress(address.getInetAddress()).isEmpty());
            }
            assertFalse(tracker.existsMysterIdentity(mysterIdentity));
            assertEquals(0, tracker.getAddresses(mysterIdentity).length);
        }

        @Test
        void losingOneFamilyTakesOnlyItsAddressesDown() throws Exception {
            var ipv6 = MysterAddress.createMysterAddress("2606:4700::1");
            var ipv4 = MysterAddress.createMysterAddress("8.8.8.8");
            var policy = mock(PeerAddressPolicy.class);
            when(policy.supports(ipv6)).thenReturn(true);
            when(policy.supports(ipv4)).thenReturn(true);
            var lastPing = new AtomicReference<PingResponse>();
            var tracker = new IdentityTracker(mockPinger, lastPing::set, _ -> {}, policy);
            try {
                for (var address : List.of(ipv6, ipv4)) {
                    tracker.addIdentity(mysterIdentity, address);
                    tracker.waitForPing(address);
                    assertTrue(tracker.isUp(address));
                }
                when(policy.supports(ipv6)).thenReturn(false);
                tracker.networkChanged();
                TrackerUtils.INVOKER.waitForThread();
                assertEquals(ipv6, lastPing.get().address());
                assertTrue(lastPing.get().isTimeout());
                assertFalse(tracker.isUp(ipv6));
                assertEquals(MysterServer.DOWN, tracker.getPing(ipv6));
                assertTrue(tracker.isUp(ipv4));
                assertEquals(Optional.of(ipv4), tracker.getBestAddress(mysterIdentity));

                when(policy.supports(ipv4)).thenReturn(false);
                tracker.networkChanged();
                assertTrue(tracker.getBestAddress(mysterIdentity).isEmpty());
                assertEquals(2, tracker.getAddresses(mysterIdentity).length);
            } finally {
                tracker.close();
            }
        }

        @Test
        void latePingCannotReviveAnUnavailableAddress() throws Exception {
            var pending = new AtomicReference<AsyncContext<PingResponse>>();
            var policy = mock(PeerAddressPolicy.class);
            when(policy.supports(testAddress)).thenReturn(true);
            var tracker = new IdentityTracker(a -> PromiseFuture.<PingResponse>newPromiseFuture(pending::set),
                                              _ -> {}, _ -> {}, policy);
            try {
                tracker.addIdentity(testIdentity, testAddress);
                when(policy.supports(testAddress)).thenReturn(false);
                tracker.networkChanged();
                pending.get().setResult(new PingResponse(testAddress, 1));
                tracker.waitForPing(testAddress);
                assertFalse(tracker.isUp(testAddress));

                when(policy.supports(testAddress)).thenReturn(true);
                tracker.networkChanged();
                assertFalse(tracker.isUp(testAddress));
                pending.get().setResult(new PingResponse(testAddress, 2));
                tracker.waitForPing(testAddress);
                assertTrue(tracker.isUp(testAddress));
                assertEquals(2, tracker.getPing(testAddress));
            } finally {
                tracker.close();
            }
        }

        @Test
        void discoveryRequiresLiveVerifiedAssociationAndPrefersFamily() throws Exception {
            var first = MysterAddress.createMysterAddress("8.8.8.8");
            var second = MysterAddress.createMysterAddress("8.8.4.4");
            var ipv6 = MysterAddress.createMysterAddress("2606:4700::1");
            var mapped = MysterAddress.createMysterAddress("::ffff:1.1.1.1");
            for (var address : java.util.List.of(first, second, ipv6)) {
                identityTracker.addIdentity(mysterIdentity, address);
                identityTracker.waitForPing(address);
            }
            assertTrue(identityTracker.selectDiscoveryAddress(mysterIdentity, first).isEmpty());
            for (var address : java.util.List.of(first, second, ipv6)) {
                identityTracker.markVerified(mysterIdentity, address, 1);
            }
            assertEquals(first, identityTracker.selectDiscoveryAddress(mysterIdentity, mapped).orElseThrow());
            assertEquals(ipv6, identityTracker.selectDiscoveryAddress(mysterIdentity, ipv6).orElseThrow());
            // The online pinger immediately retries down addresses on the tracker invoker.
            synchronized (identityTracker) {
                identityTracker.receivedDownNotification(first);
                assertEquals(second, identityTracker.selectDiscoveryAddress(mysterIdentity, first).orElseThrow());
                identityTracker.receivedDownNotification(second);
                assertEquals(ipv6, identityTracker.selectDiscoveryAddress(mysterIdentity, first).orElseThrow());
                identityTracker.addIdentity(testIdentity, ipv6);
                assertTrue(identityTracker.selectDiscoveryAddress(mysterIdentity, first).isEmpty());
            }
            identityTracker.waitForPing(ipv6);
            assertTrue(identityTracker.selectDiscoveryAddress(testIdentity, ipv6).isEmpty());
        }

        @Test
        public void testAddAndRemoveIdentity() {
            assertFalse(identityTracker.exists(testAddress));

            identityTracker.addIdentity(testIdentity, testAddress);

            assertTrue(identityTracker.exists(testAddress));
            assertEquals(testIdentity, identityTracker.getIdentity(testAddress).get());

            identityTracker.removeIdentity(testIdentity, testAddress);

            assertFalse(identityTracker.exists(testAddress));
        }

        @Test
        public void testRemoveFromManyAddresses() throws IOException {
            MysterAddress[] addresses = new MysterAddress[10];
            for (int i = 0; i < addresses.length; i++) {
                addresses[i] = MysterAddress.createMysterAddress("169.254.196." + (i + 2));
            }

            for (MysterAddress mysterAddress : addresses) {
                identityTracker.addIdentity(mysterIdentity, mysterAddress);
            }

            assertTrue(identityTracker.exists(addresses[0]));
            assertEquals(mysterIdentity, identityTracker.getIdentity(addresses[1]).get());

            assertEquals(addresses.length, identityTracker.getAddresses(mysterIdentity).length);

            identityTracker.removeIdentity(mysterIdentity, addresses[1]);

            assertEquals(addresses.length - 1, identityTracker.getAddresses(mysterIdentity).length);
            assertFalse(identityTracker.exists(addresses[1]));
            assertTrue(identityTracker.exists(addresses[2]));
            assertTrue(identityTracker.exists(addresses[0]));
        }

        @Test
        public void testAssociateAddressWithAnotherServer() throws IOException {
            PublicKey publicKey2 = createTestPublicKey();
            MysterIdentity mysterIdentity2 = new PublicKeyIdentity(publicKey2);

            MysterAddress[] addresses = new MysterAddress[10];
            for (int i = 0; i < addresses.length; i++) {
                addresses[i] = MysterAddress.createMysterAddress("169.254.196." + (i + 2));
            }

            for (MysterAddress mysterAddress : addresses) {
                identityTracker.addIdentity(mysterIdentity, mysterAddress);
            }

            assertTrue(identityTracker.exists(addresses[0]));
            assertEquals(mysterIdentity, identityTracker.getIdentity(addresses[1]).get());
            assertEquals(addresses.length, identityTracker.getAddresses(mysterIdentity).length);

            for (MysterAddress mysterAddress : addresses) {
                identityTracker.addIdentity(mysterIdentity2, mysterAddress);
            }

            assertEquals(0, identityTracker.getAddresses(mysterIdentity).length);
            assertEquals(addresses.length, identityTracker.getAddresses(mysterIdentity2).length);
            assertTrue(identityTracker.exists(addresses[1]));
            assertTrue(identityTracker.exists(addresses[2]));
            assertTrue(identityTracker.exists(addresses[0]));

            for (MysterAddress mysterAddress : addresses) {
                assertEquals(mysterIdentity2, identityTracker.getIdentity(mysterAddress).get());
            }
            PublicKey originalPublicKey = ((PublicKeyIdentity) mysterIdentity).getPublicKey();
            assertTrue(identityTracker.getIdentityFromCid(
                    fromPublicKey(originalPublicKey)).isEmpty());
            assertEquals(mysterIdentity2,
                         identityTracker.getIdentityFromCid(fromPublicKey(publicKey2)).orElseThrow());
        }

        @Test
        public void testMixNMatch() throws IOException {
            PublicKey publicKey2 = createTestPublicKey();
            MysterIdentity mysterIdentity2 = new PublicKeyIdentity(publicKey2);

            MysterIdentity mysterIdentity3 =
                    new MysterAddressIdentity(MysterAddress.createMysterAddress("169.254.196.1"));

            MysterAddress[] addresses = new MysterAddress[10];
            for (int i = 0; i < addresses.length; i++) {
                addresses[i] = MysterAddress.createMysterAddress("169.254.196." + (i + 2));
            }

            MysterAddress[] addresses2 = new MysterAddress[addresses.length];
            for (int i = 0; i < addresses2.length; i++) {
                addresses2[i] = MysterAddress.createMysterAddress("169.254.200." + (i + 2));
            }

            for (MysterAddress mysterAddress : addresses) {
                identityTracker.addIdentity(mysterIdentity, mysterAddress);
            }

            for (MysterAddress mysterAddress : addresses2) {
                identityTracker.addIdentity(mysterIdentity2, mysterAddress);
            }

            identityTracker.addIdentity(mysterIdentity3, MysterAddress.createMysterAddress("169.254.196.1"));


            assertEquals(addresses.length, identityTracker.getAddresses(mysterIdentity).length);
            assertEquals(addresses.length, identityTracker.getAddresses(mysterIdentity2).length);
            assertEquals(1, identityTracker.getAddresses(mysterIdentity3).length);

            for (MysterAddress mysterAddress : addresses) {
                assertEquals(mysterIdentity, identityTracker.getIdentity(mysterAddress).get());
            }

            for (MysterAddress mysterAddress : addresses2) {
                assertEquals(mysterIdentity2, identityTracker.getIdentity(mysterAddress).get());
            }

            assertEquals(mysterIdentity3,
                         identityTracker.getIdentity(MysterAddress.createMysterAddress("169.254.196.1")).get());
        }


        @Test
        public void testIsUpAfterPing() throws InterruptedException {
            identityTracker.addIdentity(testIdentity, testAddress);
            identityTracker.waitForPing(testAddress);
            assertTrue(identityTracker.isUp(testAddress));
        }

        @Test
        public void testGetBestAddress() throws IOException, InterruptedException {
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("127.0.0.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("11.10.10.1"));

            identityTracker.waitForPing(MysterAddress.createMysterAddress("127.0.0.1"));
            identityTracker.waitForPing(MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.waitForPing(MysterAddress.createMysterAddress("11.10.10.1"));

            Optional<MysterAddress> bestAddress = identityTracker.getBestAddress(mysterIdentity);

            assertTrue(bestAddress.isPresent());
            assertEquals(bestAddress.get(), MysterAddress.createMysterAddress("127.0.0.1"));
        }

        @Test
        public void testDeadServerListener() throws IOException, InterruptedException {
            AtomicInteger counter = new AtomicInteger();
            CountDownLatch latch = new CountDownLatch(1);
            Consumer<MysterIdentity> deadServerListener = (r) -> {
                counter.incrementAndGet();
                latch.countDown();
            };
            
            IdentityTracker identityTracker = new IdentityTracker(mockPinger,
                                                                  (_) -> {},
                                                                  deadServerListener, new PeerAddressPolicy(true, true));

            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.1"));
            identityTracker.removeIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.1"));

            latch.await();

            Assertions.assertEquals(1, counter.get());
        }

        @Test
        public void testDeadServerListenerComplex() throws IOException, InterruptedException {
            AtomicReference<MysterIdentity> identRef = new AtomicReference<>();
            CountDownLatch latch = new CountDownLatch(1);
            Consumer<MysterIdentity> deadServerListener = (r) -> {
                identRef.set(r);
                latch.countDown();
            };

            IdentityTracker identityTracker = new IdentityTracker(mockPinger,
                                                                  (_) -> {},
                                                                  deadServerListener, new PeerAddressPolicy(true, true));

            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.1"));
            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.2"));
            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.3"));
            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.4"));

            identityTracker.removeIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.1"));
            identityTracker.removeIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.2"));
            identityTracker.removeIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.4"));

            Assertions.assertFalse(latch.await(1, TimeUnit.SECONDS));
            Assertions.assertTrue(identityTracker.existsMysterIdentity(testIdentity));

            identityTracker.removeIdentity(testIdentity, MysterAddress.createMysterAddress("11.10.10.3"));

            Assertions.assertTrue(latch.await(1, TimeUnit.SECONDS));

            Assertions.assertEquals(testIdentity, identRef.get());

            Assertions.assertFalse(identityTracker.existsMysterIdentity(testIdentity));
        }

        @Test
        public void testDeadServerListenerComplex2() throws IOException, InterruptedException {
            AtomicReference<MysterIdentity> identRef = new AtomicReference<>();
            CountDownLatch latch = new CountDownLatch(1);
            Consumer<MysterIdentity> deadServerListener = (r) -> {
                identRef.set(r);
                latch.countDown();
            };

            IdentityTracker identityTracker = new IdentityTracker(mockPinger,
                                                                  (_) -> {},
                                                                  deadServerListener, new PeerAddressPolicy(true, true));

            MysterAddressIdentity testIdentity2 =
                    new MysterAddressIdentity(MysterAddress.createMysterAddress("11.10.10.2"));
            MysterAddressIdentity testIdentity3 =
                    new MysterAddressIdentity(MysterAddress.createMysterAddress("11.10.10.3"));

            Assertions.assertFalse(identityTracker.existsMysterIdentity(testIdentity2));
            Assertions.assertFalse(identityTracker.existsMysterIdentity(testIdentity));
            Assertions.assertFalse(identityTracker.existsMysterIdentity(testIdentity3));

            identityTracker.addIdentity(testIdentity, MysterAddress.createMysterAddress("127.0.0.1"));
            identityTracker.addIdentity(testIdentity2, MysterAddress.createMysterAddress("11.10.10.2"));
            identityTracker.addIdentity(testIdentity3, MysterAddress.createMysterAddress("11.10.10.3"));

            identityTracker.removeIdentity(testIdentity2, MysterAddress.createMysterAddress("11.10.10.2"));

            Assertions.assertTrue(latch.await(5, TimeUnit.SECONDS));

            Assertions.assertEquals(testIdentity2, identRef.get());

            Assertions.assertFalse(identityTracker.existsMysterIdentity(testIdentity2));
            Assertions.assertTrue(identityTracker.existsMysterIdentity(testIdentity));
            Assertions.assertTrue(identityTracker.existsMysterIdentity(testIdentity3));
        }
    }

    @Nested
    class TestCidIndex {
        private IdentityTracker identityTracker;

        @BeforeEach
        public void setup() {
            Pinger pinger = (a) -> PromiseFuture
                    .<PingResponse> newPromiseFuture(c -> c.setResult(new PingResponse(a, 1)))
                    .setInvoker(TrackerUtils.INVOKER);
            identityTracker = new IdentityTracker(pinger, (_) -> {}, (_) -> {}, new PeerAddressPolicy(true, true));
        }

        @Test
        void addressOnlyIdentitiesAreExcludedFromCidWalk() throws Exception {
            PublicKeyIdentity publicKeyIdentity = new PublicKeyIdentity(new FakePublicKey(1));
            MysterAddress publicKeyAddress = MysterAddress.createMysterAddress("10.1.1.1");
            MysterAddress addressOnlyAddress = MysterAddress.createMysterAddress("10.1.1.2");
            MysterIdentity addressOnlyIdentity = new MysterAddressIdentity(addressOnlyAddress);

            identityTracker.addIdentity(publicKeyIdentity, publicKeyAddress);
            identityTracker.addIdentity(addressOnlyIdentity, addressOnlyAddress);

            assertEquals(publicKeyIdentity, identityTracker.getIdentityFromCid(ServerCid.fromPublicKey(publicKeyIdentity.getPublicKey())).get());

            List<PublicKeyIdentity> right = new ArrayList<>();
            identityTracker.findClosest(ServerCid.fromPublicKey(publicKeyIdentity.getPublicKey()).plusPowerOfTwo(1),
                                        IdentityTracker.Direction.RIGHT,
                                        candidate -> {
                                            right.add(candidate);
                                            return true;
                                        });

            assertEquals(List.of(publicKeyIdentity), right);
        }

        @Test
        void publicKeyCidIndexIsRemovedOnlyAfterLastAddress() throws Exception {
            PublicKeyIdentity identity = new PublicKeyIdentity(new FakePublicKey(2));
            MysterAddress first = MysterAddress.createMysterAddress("10.1.2.1");
            MysterAddress second = MysterAddress.createMysterAddress("10.1.2.2");

            identityTracker.addIdentity(identity, first);
            identityTracker.addIdentity(identity, second);
            assertEquals(identity, identityTracker.getIdentityFromCid(ServerCid.fromPublicKey(identity.getPublicKey())).get());

            identityTracker.removeIdentity(identity, first);
            assertEquals(identity, identityTracker.getIdentityFromCid(ServerCid.fromPublicKey(identity.getPublicKey())).get());

            identityTracker.removeIdentity(identity, second);
            assertTrue(identityTracker.getIdentityFromCid(ServerCid.fromPublicKey(identity.getPublicKey())).isEmpty());
        }

        @Test
        void directionalWalksReturnClosestOutwardWithWraparound() throws Exception {
            List<PublicKeyIdentity> ordered = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                ordered.add(new PublicKeyIdentity(new FakePublicKey(100 + i)));
            }
            ordered.sort(Comparator.comparing(identity -> fromPublicKey(identity.getPublicKey())));

            for (int i = 0; i < ordered.size(); i++) {
                identityTracker.addIdentity(ordered.get(i), MysterAddress.createMysterAddress("10.2.2." + (i + 1)));
            }

            ServerCid target = ServerCid.fromPublicKey(ordered.get(2).getPublicKey());
            List<PublicKeyIdentity> left = collect(target, IdentityTracker.Direction.LEFT, 4);
            List<PublicKeyIdentity> right = collect(target, IdentityTracker.Direction.RIGHT, 4);

            assertEquals(List.of(ordered.get(1), ordered.get(0), ordered.get(5), ordered.get(4)), left);
            assertEquals(List.of(ordered.get(3), ordered.get(4), ordered.get(5), ordered.get(0)), right);
        }

        private List<PublicKeyIdentity> collect(ServerCid target, IdentityTracker.Direction direction, int limit) {
            List<PublicKeyIdentity> results = new ArrayList<>();
            identityTracker.findClosest(target, direction, candidate -> {
                results.add(candidate);
                return results.size() < limit;
            });
            return results;
        }
    }

    @Nested
    class TestOfflinePinger {
        private IdentityTracker identityTracker;
        private static PublicKeyIdentity mysterIdentity;

        @BeforeAll
        public static void setUpAll() throws IOException {
            PublicKey publicKey = createTestPublicKey();
            mysterIdentity = new PublicKeyIdentity(publicKey);
        }

        @BeforeEach
        public void setup() {
            Pinger pinger = (a) -> {
                return PromiseFuture
                        .<PingResponse> newPromiseFuture(c -> c.setResult(new PingResponse(a, -1)))
                        .setInvoker(TrackerUtils.INVOKER);
            };
            identityTracker = new IdentityTracker(pinger, (_) -> {}, (_)->{}, new PeerAddressPolicy(true, true));
        }

        @Test
        public void testGetBestAddressOfflineWithLoopback()
                throws IOException, InterruptedException {
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("127.0.0.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("11.10.10.1"));

            identityTracker.waitForPing(MysterAddress.createMysterAddress("127.0.0.1"));
            identityTracker.waitForPing(MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.waitForPing(MysterAddress.createMysterAddress("11.10.10.1"));

            Optional<MysterAddress> bestAddress = identityTracker.getBestAddress(mysterIdentity);

            assertTrue(bestAddress.isPresent());
            assertEquals(bestAddress.get(), MysterAddress.createMysterAddress("127.0.0.1"));
        }

        @Test
        public void testGetBestAddressOffline() throws IOException, InterruptedException {
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("11.10.10.1"));

            identityTracker.waitForPing(MysterAddress.createMysterAddress("192.168.1.1"));
            identityTracker.waitForPing(MysterAddress.createMysterAddress("11.10.10.1"));

            Optional<MysterAddress> bestAddress = identityTracker.getBestAddress(mysterIdentity);

            assertTrue(bestAddress.isPresent());
            assertEquals(bestAddress.get(), MysterAddress.createMysterAddress("11.10.10.1"));
        }

        @Test
        public void testGetBestAddressOfflineLanAddressesOnly()
                throws IOException, InterruptedException {
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("192.168.1.1"));

            identityTracker.waitForPing(MysterAddress.createMysterAddress("192.168.1.1"));

            Optional<MysterAddress> bestAddress = identityTracker.getBestAddress(mysterIdentity);

            assertTrue(bestAddress.isPresent());
            assertEquals(bestAddress.get(), MysterAddress.createMysterAddress("192.168.1.1"));
        }

        @Test
        public void testGetBestAddressOfflineLanLoopbackOnly()
                throws IOException, InterruptedException {
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("127.0.0.1"));

            identityTracker.waitForPing(MysterAddress.createMysterAddress("127.0.0.1"));

            Optional<MysterAddress> bestAddress = identityTracker.getBestAddress(mysterIdentity);

            assertTrue(bestAddress.isPresent());
            assertEquals(bestAddress.get(), MysterAddress.createMysterAddress("127.0.0.1"));
        }
    }

    @Nested
    class TestCleanupOld {
        private PublicKeyIdentity mysterIdentity;
        private Pinger pinger;        
        
        @BeforeEach
        public void setup() throws IOException {
            MysterAddress firstOnlineAddress =
                    MysterAddress.createMysterAddress("10.10.10.1");
            MysterAddress secondOnlineAddress =
                    MysterAddress.createMysterAddress("222.1.2.3");
            pinger = (a) -> {
                int responseTime = a.equals(firstOnlineAddress)
                        || a.equals(secondOnlineAddress) ? 1 : -1;
                
                final int stupidWorkAround = responseTime;
                
                return PromiseFuture
                        .<PingResponse> newPromiseFuture(c -> c.setResult(new PingResponse(a, stupidWorkAround)))
                        .setInvoker(TrackerUtils.INVOKER);
            };

            PublicKey publicKey = createTestPublicKey();
            mysterIdentity = new PublicKeyIdentity(publicKey);
        }

        
        @Test
        public void testBasicFunctionality() throws IOException, InterruptedException {
            Consumer<PingResponse> pingListener = (_) -> {
            };

            IdentityTracker identityTracker = new IdentityTracker(pinger,
                                                                  pingListener,
                                                                  (_)->{}, new PeerAddressPolicy(true, true));
            
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("10.10.10.1"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("10.10.10.2"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("10.10.10.3"));
            
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("12.1.2.3"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("222.1.2.3"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("24.10.10.3"));
            
            TrackerUtils.INVOKER.waitForThread();
            
            MysterAddress[] addresses = identityTracker.getAddresses(mysterIdentity);
            Assertions.assertEquals(6, addresses.length);
            
            Optional<MysterAddress> best = identityTracker.getBestAddress(mysterIdentity);
            Assertions.assertTrue(best.isPresent());
            Assertions.assertEquals(MysterAddress.createMysterAddress("10.10.10.1"), best.get());
            
            Assertions.assertTrue(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.1")));
            Assertions.assertTrue(identityTracker.isUp(MysterAddress.createMysterAddress("222.1.2.3")));
            
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.2")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("24.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("12.1.2.3")));
            
            identityTracker.cleanUpOldAddresses(mysterIdentity);
            Assertions.assertEquals(2, identityTracker.getAddresses(mysterIdentity).length);
            Assertions.assertTrue(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.1")));
            Assertions.assertTrue(identityTracker.isUp(MysterAddress.createMysterAddress("222.1.2.3")));
        }
        
        @Test
        public void testNoCleanupOnEverythingDown() throws IOException, InterruptedException {
            Consumer<PingResponse> pingListener = (_) -> {
            };

            IdentityTracker identityTracker = new IdentityTracker(pinger,
                                                                  pingListener,
                                                                  (_)->{}, new PeerAddressPolicy(true, true));
            
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("10.10.10.2"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("10.10.10.3"));
            
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("12.1.2.3"));
            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("24.10.10.3"));
            
            TrackerUtils.INVOKER.waitForThread();
            
            MysterAddress[] addresses = identityTracker.getAddresses(mysterIdentity);
            Assertions.assertEquals(4, addresses.length);
            
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.2")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("24.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("12.1.2.3")));
            Set<MysterAddress> addressSet = new HashSet<MysterAddress>(Arrays.asList( addresses));
            Assertions.assertTrue(addressSet.contains(MysterAddress.createMysterAddress("10.10.10.2")));
            Assertions.assertTrue(addressSet.contains(MysterAddress.createMysterAddress("10.10.10.3")));
            Assertions.assertTrue(addressSet.contains(MysterAddress.createMysterAddress("24.10.10.3")));
            Assertions.assertTrue(addressSet.contains(MysterAddress.createMysterAddress("12.1.2.3")));
            
            identityTracker.cleanUpOldAddresses(mysterIdentity);
            Assertions.assertEquals(4, identityTracker.getAddresses(mysterIdentity).length);
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.2")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("10.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("24.10.10.3")));
            Assertions.assertFalse(identityTracker.isUp(MysterAddress.createMysterAddress("12.1.2.3")));
            
            Set<MysterAddress> addressSet2 = new HashSet<MysterAddress>(Arrays.asList( identityTracker.getAddresses(mysterIdentity)));
            Assertions.assertTrue(addressSet2.contains(MysterAddress.createMysterAddress("10.10.10.2")));
            Assertions.assertTrue(addressSet2.contains(MysterAddress.createMysterAddress("10.10.10.3")));
            Assertions.assertTrue(addressSet2.contains(MysterAddress.createMysterAddress("24.10.10.3")));
            Assertions.assertTrue(addressSet2.contains(MysterAddress.createMysterAddress("12.1.2.3")));
        }
    }
    

    @Nested
    class TestPingEvents {
        private PublicKeyIdentity mysterIdentity;
        private Pinger pinger;

        @BeforeEach
        public void setup() throws IOException {
            pinger = (a) -> {
                return PromiseFuture
                        .<PingResponse> newPromiseFuture(c -> c.setResult(new PingResponse(a, -1)))
                        .setInvoker(TrackerUtils.INVOKER);
            };

            PublicKey publicKey = createTestPublicKey();
            mysterIdentity = new PublicKeyIdentity(publicKey);
        }

        @Test
        public void testBasicPingEvents() throws IOException, InterruptedException {
            AtomicInteger counter = new AtomicInteger();
            CountDownLatch latch = new CountDownLatch(1);
            Consumer<PingResponse> pingListener = (r) -> {
                counter.incrementAndGet();
                latch.countDown();
            };

            IdentityTracker identityTracker = new IdentityTracker(pinger,
                                                                  pingListener,
                                                                  (_)->{}, new PeerAddressPolicy(true, true));

            identityTracker.addIdentity(mysterIdentity, MysterAddress.createMysterAddress("11.10.10.1"));

            latch.await();

            Assertions.assertEquals(1, counter.get());
        }
    }


    private static PublicKey createTestPublicKey() throws IOException {
        File f = File.createTempFile("TestIdentityTracker", null);
        f.deleteOnExit();
        f.delete(); // we want to create a new store..

        Identity identity = new Identity(f.getName(), f.getParentFile());

        PublicKey publicKey = identity.getMainIdentity().get().getPublic();
        return publicKey;
    }

    private static class FakePublicKey implements PublicKey {
        private final byte[] encoded;

        private FakePublicKey(int seed) {
            encoded = new byte[32];
            for (int i = 0; i < encoded.length; i++) {
                encoded[i] = (byte) (seed + i);
            }
        }

        @Override
        public String getAlgorithm() {
            return "RSA";
        }

        @Override
        public String getFormat() {
            return "X.509";
        }

        @Override
        public byte[] getEncoded() {
            return encoded.clone();
        }
    }
}
