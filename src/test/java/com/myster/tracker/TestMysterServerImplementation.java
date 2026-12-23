package com.myster.tracker;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.List;
import java.util.concurrent.Semaphore;

import com.myster.net.PeerAddressPolicy;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.general.thread.PromiseFuture;
import com.general.util.MapPreferences;
import com.myster.identity.Identity;
import com.myster.mml.MessagePak;
import com.myster.net.MysterAddress;
import com.myster.net.ServerStatsCard;
import com.myster.net.datagram.client.PingResponse;
import com.myster.type.MysterType;

class TestMysterServerImplementation {
//   private static final Logger log = Logger.getLogger(TestMysterServerPoolImpl.class.getName());
    
    // JUnit 5 will automatically create and clean up this temporary directory
    @TempDir
    static Path tempDir; 

    private static String keystoreFilename = "testIdentity.keystore";
    private static File keystorePath;
    private static Identity identity;
    
    @BeforeAll
    static void setupAll() {
        keystorePath = tempDir.toFile();
        identity = new Identity(keystoreFilename, keystorePath);
    }

    private static ServerStatsCard reply(MessagePak stats) throws IOException {
        stats.putString(ServerStatsCard.DESTINATION, "192.0.2.1:53000");
        stats.putStringArray(ServerStatsCard.PUBLIC_ADDRESSES);
        return ServerStatsCard.decode(stats, false);
    }

    @Test
    void savesMixedAddressesAsIndividualTokens() throws Exception {
        var prefs = new MapPreferences();
        var ipv4 = new MysterAddress(InetAddress.ofLiteral("192.0.2.4"));
        var ipv6 = new MysterAddress(InetAddress.ofLiteral("2001:db8::1"), 7000);
        var id = new MysterAddressIdentity(ipv6);
        var provider = mock(IdentityProvider.class);
        when(provider.getAddresses(id)).thenReturn(new MysterAddress[] { ipv6, ipv4 });
        var stats = MessagePak.newEmpty();
        stats.putInt(ServerStatsCard.NUMBER_OF_FILES + new MysterType(new byte[16]), 0);
        var server = new MysterServerImplementation(prefs, provider, reply(stats), id, ipv6);
        server.save();
        Assertions.assertEquals("[2001:db8::1]:7000 192.0.2.4",
                prefs.get(MysterServerImplementation.ADDRESSES, null));
        var restored = MysterServerImplementation.extractAddresses(prefs);
        Assertions.assertEquals(List.of(ipv6, ipv4), restored);
        Assertions.assertEquals(id, MysterServerImplementation.extractIdentity(prefs, "test", restored).orElseThrow());
    }

    @Test
    void anonymousIdentityUsesTheFirstUsableAddress() throws Exception {
        var prefs = new MapPreferences();
        prefs.put(MysterServerImplementation.ADDRESSES, "[bad] :: 0.0.0.0 [2001:db8::1]:7000 192.0.2.4");
        var addresses = MysterServerImplementation.extractAddresses(prefs);
        var first = MysterAddress.createMysterAddress("[2001:db8::1]:7000");
        Assertions.assertEquals(List.of(first, MysterAddress.createMysterAddress("192.0.2.4")), addresses);
        Assertions.assertEquals(new MysterAddressIdentity(first),
                MysterServerImplementation.extractIdentity(prefs, "test", addresses).orElseThrow());
    }

    @Test
    void testBasicsAlsoPing() throws Exception {
        Semaphore sem = new Semaphore(0);
        
        MapPreferences p = new MapPreferences();
        IdentityTracker it = new IdentityTracker(a -> PromiseFuture.newPromiseFuture(new PingResponse(a, 1)),
                                                 (_)->{ sem.release(); },
                                                 (_)->{}, new PeerAddressPolicy(true, true));
        MysterAddress address = MysterAddress.createMysterAddress("192.0.2.1");
        
        
        PublicKey publicKey = identity.getMainIdentity().get().getPublic();
        MysterType type = new MysterType(publicKey);
        byte[] key = publicKey.getEncoded(); // this is the Full key now
        MysterIdentity id = new PublicKeyIdentity(publicKey);
        MessagePak stats = MessagePak.newEmpty();
        stats.putString(ServerStatsCard.SERVER_NAME, "Mr. Magoo");
        stats.putString(ServerStatsCard.MYSTER_VERSION, "10");
        stats.putByteArray(ServerStatsCard.IDENTITY, key);
        stats.putLong(ServerStatsCard.UPTIME, 1000l);
        stats.putInt(ServerStatsCard.PORT, 1234);
        stats.putInt(ServerStatsCard.NUMBER_OF_FILES + type, 0); // the toString of type is the right string value for here
        
        MysterServerImplementation impl = new MysterServerImplementation(p, it, reply(stats), id, address);
        var expected = new MysterAddress(address.getInetAddress(), 1234);
        var addresses = impl.getAddresses();
        
        Assertions.assertArrayEquals(new MysterAddress[]{expected}, addresses);
        
        Assertions.assertEquals(expected, impl.getBestAddress().get());
        
        MysterServer server = impl.getInterface();
        Assertions.assertEquals("Mr. Magoo", server.getServerName()); 
        Assertions.assertArrayEquals(new MysterAddress[]{expected}, server.getAddresses());
        Assertions.assertEquals(expected, server.getBestAddress().get());
        sem.acquire();
        
        Assertions.assertArrayEquals(new MysterAddress[]{expected}, server.getUpAddresses());
    }

    @Test
    void descriptionIsBoundedPersistedAndClearedForLegacyStats() throws Exception {
        MapPreferences preferences = new MapPreferences();
        MysterAddress address = MysterAddress.createMysterAddress("192.0.2.1");
        MysterIdentity serverIdentity = new MysterAddressIdentity(address);
        IdentityProvider provider = mock(IdentityProvider.class);
        when(provider.getAddresses(serverIdentity)).thenReturn(new MysterAddress[] { address });
        MessagePak stats = MessagePak.newEmpty();
        String fileCountPath = ServerStatsCard.NUMBER_OF_FILES + new MysterType(new byte[16]);
        stats.putInt(fileCountPath, 0);
        stats.putString(ServerStatsCard.SERVER_DESCRIPTION, "🙂".repeat(256));

        MysterServerImplementation impl = new MysterServerImplementation(
                preferences, provider, reply(stats), serverIdentity, address);
        Assertions.assertEquals("🙂".repeat(255), impl.getInterface().getServerDescription());
        MysterServerImplementation reloaded = new MysterServerImplementation(
                preferences, provider, serverIdentity);
        Assertions.assertEquals("🙂".repeat(255), reloaded.getInterface().getServerDescription());

        stats.putString(ServerStatsCard.SERVER_DESCRIPTION, "");
        impl.refreshStats(reply(stats), address);
        reloaded = new MysterServerImplementation(preferences, provider, serverIdentity);
        Assertions.assertEquals("", reloaded.getInterface().getServerDescription());

        stats.putString(ServerStatsCard.SERVER_DESCRIPTION, "Description before legacy update");
        impl.refreshStats(reply(stats), address);
        MessagePak legacyStats = MessagePak.newEmpty();
        legacyStats.putInt(fileCountPath, 0);
        impl.refreshStats(reply(legacyStats), address);
        Assertions.assertEquals("", impl.getInterface().getServerDescription());
        reloaded = new MysterServerImplementation(preferences, provider, serverIdentity);
        Assertions.assertEquals("", reloaded.getInterface().getServerDescription());

        preferences.remove(MysterServerImplementation.SERVER_DESCRIPTION);
        reloaded = new MysterServerImplementation(preferences, provider, serverIdentity);
        Assertions.assertEquals("", reloaded.getInterface().getServerDescription());
    }
}
