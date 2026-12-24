package me.tamkungz.nativecache.internal.session;

public final class FetchOutcome {
    public enum Kind {
        OK, MISSING, FAILED
    }

    public final Kind kind;
    public final String path;
    public final long size;
    public final String source;
    public final String etag;
    public final String lastModified;
    public final String contentType;
    public final String message;

    private FetchOutcome(Kind kind, String path, long size, String source, String etag, String lastModified,
            String contentType, String message) {
        this.kind = kind;
        this.path = path;
        this.size = size;
        this.source = source;
        this.etag = etag;
        this.lastModified = lastModified;
        this.contentType = contentType;
        this.message = message;
    }

    public static FetchOutcome parse(String line) {
        String[] parts = line.split("\t", -1);
        switch (parts[0]) {
            case "ok":
                if (parts.length < 7) {
                    return new FetchOutcome(Kind.FAILED, null, 0, "", "", "", "", "unexpected response from the native engine: " + line);
                }
                return new FetchOutcome(Kind.OK, parts[1], Long.parseLong(parts[2]), parts[3], parts[4], parts[5], parts[6], null);
            case "miss":
                return new FetchOutcome(Kind.MISSING, null, 0, "", "", "", "", parts.length > 1 ? parts[1] : "");
            default:
                return new FetchOutcome(Kind.FAILED, null, 0, "", "", "", "", parts.length > 1 ? parts[1] : line);
        }
    }
}
