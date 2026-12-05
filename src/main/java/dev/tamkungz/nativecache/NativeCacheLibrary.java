package dev.tamkungz.nativecache;

import com.sun.jna.Library;
import com.sun.jna.Pointer;

public interface NativeCacheLibrary extends Library {
    Pointer nc_open(String root, int concurrency);

    void nc_close(Pointer handle);

    Pointer nc_fetch_many(Pointer handle, String requests);

    Pointer nc_stats(Pointer handle);

    void nc_free_string(Pointer value);
}
