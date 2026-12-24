package me.tamkungz.nativecache.internal.network;

public final class NetworkSettings {
    private NetworkSettings() {
    }

    public static String describe() {
        StringBuilder out = new StringBuilder();
        ProxySettings.append(out, "http", "80");
        ProxySettings.append(out, "https", "443");
        String direct = System.getProperty("http.nonProxyHosts", "localhost|127.*|[::1]|0.0.0.0|[::0]");
        if (!direct.isEmpty()) {
            out.append("nonproxy\t").append(direct).append('\n');
        }
        TrustedCertificates.append(out);
        return out.toString();
    }
}
