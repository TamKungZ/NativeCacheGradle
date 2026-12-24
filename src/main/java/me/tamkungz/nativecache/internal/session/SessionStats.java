package me.tamkungz.nativecache.internal.session;

public final class SessionStats {
    public final long hits;
    public final long misses;
    public final long bytes;
    public final long revalidated;

    public SessionStats(long hits, long misses, long bytes, long revalidated) {
        this.hits = hits;
        this.misses = misses;
        this.bytes = bytes;
        this.revalidated = revalidated;
    }
}
