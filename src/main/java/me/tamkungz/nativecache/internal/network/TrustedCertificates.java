package me.tamkungz.nativecache.internal.network;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Base64;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.gradle.api.GradleException;

final class TrustedCertificates {
    private TrustedCertificates() {
    }

    static void append(StringBuilder out) {
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore) null);
            Base64.Encoder encoder = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII));
            for (TrustManager manager : factory.getTrustManagers()) {
                if (!(manager instanceof X509TrustManager)) {
                    continue;
                }
                for (X509Certificate certificate : ((X509TrustManager) manager).getAcceptedIssuers()) {
                    out.append("-----BEGIN CERTIFICATE-----\n")
                            .append(encoder.encodeToString(certificate.getEncoded()))
                            .append("\n-----END CERTIFICATE-----\n");
                }
            }
        } catch (GeneralSecurityException e) {
            throw new GradleException("native-cache: cannot read the JVM trust store: " + e, e);
        }
    }
}
