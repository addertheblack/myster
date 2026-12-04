package com.myster.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.myster.identity.Identity;

class TestIdentityKeyManager {
    @TempDir
    Path directory;

    @Test
    void socketAndEngineAliasesIdentifyTheExistingIdentityKeyAndCertificate() {
        var identity = new Identity("aliases", directory.toFile());
        var keys = new IdentityKeyManager(identity);
        String client = keys.chooseClientAlias(new String[] {"EC", "RSA"}, null, null);
        String server = keys.chooseServerAlias("RSA", null, null);
        assertNotNull(client);
        assertEquals(client, server);
        assertEquals(client, keys.chooseEngineClientAlias(new String[] {"EC", "RSA"}, null, null));
        assertEquals(server, keys.chooseEngineServerAlias("RSA", null, null));
        assertEquals(identity.getMainIdentity().orElseThrow().getPrivate(), keys.getPrivateKey(server));
        assertArrayEquals(identity.getMainIdentityCertificateChain().orElseThrow(), keys.getCertificateChain(client));
        assertNull(keys.chooseEngineClientAlias(new String[] {"EC"}, null, null));
        assertNull(keys.chooseEngineServerAlias("EC", null, null));
    }
}
