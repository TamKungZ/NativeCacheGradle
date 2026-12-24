package me.tamkungz.nativecache.internal.session;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import com.sun.jna.Pointer;
import me.tamkungz.nativecache.internal.library.NativeCacheLibrary;
import me.tamkungz.nativecache.internal.network.NetworkSettings;
import org.gradle.api.GradleException;

public final class NativeSession implements AutoCloseable {
    private final NativeCacheLibrary library;
    private final Pointer handle;

    public NativeSession(NativeCacheLibrary library, File root, int concurrency) {
        this.library = library;
        this.handle = library.nc_open_with(root.getAbsolutePath(), concurrency, NetworkSettings.describe());
        if (handle == null) {
            String reason = takeString(library.nc_last_error());
            throw new GradleException("native-cache: " + (reason == null ? "could not open the cache at " + root : reason));
        }
    }

    public List<FetchOutcome> fetchMany(List<FetchRequest> requests) {
        StringBuilder payload = new StringBuilder();
        for (FetchRequest request : requests) {
            String line = request.line();
            if (request.url.isEmpty() || hasSeparator(request.url)
                    || hasSeparator(request.authName == null ? "" : request.authName)
                    || hasSeparator(request.authValue == null ? "" : request.authValue)) {
                throw new GradleException("native-cache: invalid request for '" + request.url + "', URLs and credentials cannot contain tabs or line breaks");
            }
            if (payload.length() > 0) {
                payload.append('\n');
            }
            payload.append(line);
        }
        String response = takeString(library.nc_fetch_many(handle, payload.toString()));
        if (response == null) {
            throw new GradleException("native-cache: the native engine returned no result");
        }
        if (response.startsWith("panic\t")) {
            throw new GradleException("native-cache: internal error in the native engine: " + response.substring(6));
        }
        String[] lines = response.split("\n", -1);
        if (lines.length != requests.size()) {
            throw new GradleException("native-cache: the native engine returned " + lines.length + " results for " + requests.size() + " requests");
        }
        List<FetchOutcome> outcomes = new ArrayList<>();
        for (String line : lines) {
            outcomes.add(FetchOutcome.parse(line));
        }
        return outcomes;
    }

    public void put(String key, File source) {
        if (library.nc_put(handle, key, source.getAbsolutePath()) != 0) {
            throw new GradleException("native-cache: " + takeString(library.nc_last_error()));
        }
    }

    public String get(String key) {
        return takeString(library.nc_get(handle, key));
    }

    public SessionStats stats() {
        String[] parts = split(takeString(library.nc_stats(handle)), 4);
        return new SessionStats(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]), Long.parseLong(parts[3]));
    }

    public CacheUsage usage() {
        String[] parts = split(takeString(library.nc_usage(handle)), 3);
        return new CacheUsage(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
    }

    public PruneResult prune(long maxAgeSeconds, long maxBytes) {
        String[] parts = split(takeString(library.nc_prune(handle, Math.max(0, maxAgeSeconds), Math.max(0, maxBytes))), 4);
        return new PruneResult(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]), Long.parseLong(parts[3]));
    }

    private static String[] split(String text, int expected) {
        String[] parts = text == null ? new String[0] : text.split("\t");
        if (parts.length != expected) {
            throw new GradleException("native-cache: unexpected response from the native engine: " + text);
        }
        return parts;
    }

    @Override
    public void close() {
        library.nc_close(handle);
    }

    private static boolean hasSeparator(String value) {
        return value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\t') >= 0;
    }

    private String takeString(Pointer pointer) {
        if (pointer == null) {
            return null;
        }
        try {
            return pointer.getString(0, "UTF-8");
        } finally {
            library.nc_free_string(pointer);
        }
    }
}
