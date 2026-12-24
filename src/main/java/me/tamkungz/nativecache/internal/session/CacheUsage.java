package me.tamkungz.nativecache.internal.session;

public final class CacheUsage {
    public final long entries;
    public final long objects;
    public final long bytes;

    public CacheUsage(long entries, long objects, long bytes) {
        this.entries = entries;
        this.objects = objects;
        this.bytes = bytes;
    }
}
