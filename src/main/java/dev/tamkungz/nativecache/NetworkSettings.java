package dev.tamkungz.nativecache;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Base64;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.gradle.api.GradleException;

final class NetworkSettings {
    private NetworkSettings() {
    }

    static String describe() {
        StringBuilder out = new StringBuilder();
        proxy(out, "http", "80");
        proxy(out, "https", "443");
        String direct = System.getProperty("http.nonProxyHosts", "localhost|127.*|[::1]|0.0.0.0|[::0]");
        if (!direct.isEmpty()) {
            out.append("nonproxy\t").append(direct).append('\n');
        }
        trustedCertificates(out);
        return out.toString();
    }

    private static void proxy(StringBuilder out, String scheme, String defaultPort) {
        String host = System.getProperty(scheme + ".proxyHost");
        if (host == null || host.isEmpty()) {
            return;
        }
        out.append(scheme).append('\t');
        String user = System.getProperty(scheme + ".proxyUser");
        if (user != null && !user.isEmpty()) {
            String password = System.getProperty(scheme + ".proxyPassword", "");
            if (password.indexOf('@') >= 0 || user.indexOf(':') >= 0 || user.indexOf('@') >= 0) {
                throw new GradleException("native-cache: a proxy user name with ':' or '@', or a proxy password with '@', is not supported");
            }
            out.append(user).append(':').append(password).append('@');
        }
        out.append(host).append(':').append(System.getProperty(scheme + ".proxyPort", defaultPort)).append('\n');
    }

    private static void trustedCertificates(StringBuilder out) {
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
