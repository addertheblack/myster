package com.myster.net;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Optional;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import com.myster.identity.Identity;

/** Creates TLS contexts using the Myster node identity and optional host key pin. */
public final class TlsContextUtils {
    private TlsContextUtils() {
    }

    public static SSLContext create(Identity identity, Optional<PublicKey> expectedHostKey)
            throws IOException {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(new KeyManager[] { new IdentityKeyManager(identity) },
                    new TrustManager[] { new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {
                            // Peers present their own node identity. Sections authorize the CID.
                        }

                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType)
                                throws CertificateException {
                            if (expectedHostKey.isPresent()
                                    && (chain.length == 0
                                            || !expectedHostKey.get().equals(chain[0].getPublicKey()))) {
                                throw new CertificateException("Server certificate does not match expected identity");
                            }
                        }

                        @Override
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    } }, new SecureRandom());
            return context;
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not initialize Myster TLS", e);
        }
    }
}
