package me.tamkungz.nativecache.internal.session;

public final class FetchRequest {
    public final String url;
    public final String sha256;
    public final boolean head;
    public final boolean revalidate;
    public final boolean offline;
    public final long maxAgeSeconds;
    public final long missingTtlSeconds;
    public final String authName;
    public final String authValue;

    public FetchRequest(String url, String sha256) {
        this(url, sha256, false, false, false, -1, 0, null, null);
    }

    public FetchRequest(String url, String sha256, boolean head, boolean revalidate, boolean offline, long maxAgeSeconds,
            long missingTtlSeconds, String authName, String authValue) {
        this.url = url;
        this.sha256 = sha256;
        this.head = head;
        this.revalidate = revalidate;
        this.offline = offline;
        this.maxAgeSeconds = maxAgeSeconds;
        this.missingTtlSeconds = missingTtlSeconds;
        this.authName = authName;
        this.authValue = authValue;
    }

    public String line() {
        String flags = (revalidate ? "r" : "") + (offline ? "o" : "");
        String[] fields = {
            url,
            sha256 == null ? "" : sha256,
            head ? "head" : "",
            flags,
            maxAgeSeconds < 0 ? "" : Long.toString(maxAgeSeconds),
            missingTtlSeconds <= 0 ? "" : Long.toString(missingTtlSeconds),
            authName == null ? "" : authName,
            authValue == null ? "" : authValue
        };
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                out.append('\t');
            }
            out.append(fields[i]);
        }
        return out.toString();
    }
}
