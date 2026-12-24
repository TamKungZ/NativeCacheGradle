package me.tamkungz.nativecache.internal.session;

public final class PruneResult {
    public final long entries;
    public final long objects;
    public final long bytes;
    public final long errors;

    public PruneResult(long entries, long objects, long bytes, long errors) {
        this.entries = entries;
        this.objects = objects;
        this.bytes = bytes;
        this.errors = errors;
    }
}
