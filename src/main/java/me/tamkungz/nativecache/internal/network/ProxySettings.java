package me.tamkungz.nativecache.internal.network;

import org.gradle.api.GradleException;

final class ProxySettings {
    private ProxySettings() {
    }

    static void append(StringBuilder out, String scheme, String defaultPort) {
        String host = System.getProperty(scheme + ".proxyHost");
        if (host == null || host.isEmpty()) {
            return;
        }
        out.append(scheme).append('\t');
        String user = System.getProperty(scheme + ".proxyUser");
        if (user != null && !user.isEmpty()) {
            String password = System.getProperty(scheme + ".proxyPassword", "");
            if (user.indexOf(':') >= 0) {
                throw new GradleException("native-cache: a proxy user name containing ':' is not supported");
            }
            out.append(user).append(':').append(password).append('@');
        }
        out.append(host).append(':').append(System.getProperty(scheme + ".proxyPort", defaultPort)).append('\n');
    }
}
