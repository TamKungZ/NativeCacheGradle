package me.tamkungz.nativecache.internal.library;

import com.sun.jna.Library;
import com.sun.jna.Pointer;

public interface NativeCacheLibrary extends Library {
    Pointer nc_open_with(String root, int concurrency, String network);

    Pointer nc_last_error();

    void nc_close(Pointer handle);

    Pointer nc_fetch_many(Pointer handle, String requests);

    Pointer nc_stats(Pointer handle);

    Pointer nc_usage(Pointer handle);

    Pointer nc_prune(Pointer handle, long maxAgeSeconds, long maxBytes);

    int nc_put(Pointer handle, String key, String source);

    Pointer nc_get(Pointer handle, String key);

    void nc_free_string(Pointer value);
}
