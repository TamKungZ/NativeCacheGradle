package dev.tamkungz.nativecache;

import com.sun.jna.Pointer;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.gradle.api.GradleException;

final class NativeSession implements AutoCloseable {
    enum Kind {
        OK, MISSING, FAILED
    }

    static final class Request {
        final String url;
        final String sha256;

        Request(String url, String sha256) {
            this.url = url;
            this.sha256 = sha256;
        }
    }

    static final class Outcome {
        final Kind kind;
        final String path;
        final long size;
        final boolean fromCache;
        final String etag;
        final String lastModified;
        final String contentType;
        final String message;

        private Outcome(Kind kind, String path, long size, boolean fromCache, String etag, String lastModified,
                String contentType, String message) {
            this.kind = kind;
            this.path = path;
            this.size = size;
            this.fromCache = fromCache;
            this.etag = etag;
            this.lastModified = lastModified;
            this.contentType = contentType;
            this.message = message;
        }

        static Outcome parse(String line) {
            String[] parts = line.split("\t", -1);
            switch (parts[0]) {
                case "ok":
                    if (parts.length < 7) {
                        return new Outcome(Kind.FAILED, null, 0, false, "", "", "", "Malformed native response: " + line);
                    }
                    return new Outcome(Kind.OK, parts[1], Long.parseLong(parts[2]), "1".equals(parts[3]), parts[4], parts[5],
                            parts[6], null);
                case "miss":
                    return new Outcome(Kind.MISSING, null, 0, false, "", "", "", parts.length > 1 ? parts[1] : "");
                default:
                    return new Outcome(Kind.FAILED, null, 0, false, "", "", "", parts.length > 1 ? parts[1] : line);
            }
        }
    }

    static final class Stats {
        final long hits;
        final long misses;
        final long bytes;

        Stats(long hits, long misses, long bytes) {
            this.hits = hits;
            this.misses = misses;
            this.bytes = bytes;
        }
    }

    private final NativeCacheLibrary library;
    private final Pointer handle;

    NativeSession(NativeCacheLibrary library, File root, int concurrency) {
        this.library = library;
        this.handle = library.nc_open(root.getAbsolutePath(), concurrency);
        if (handle == null) {
            throw new GradleException("Could not open native cache at " + root);
        }
    }

    List<Outcome> fetchMany(List<Request> requests) {
        StringBuilder payload = new StringBuilder();
        for (Request request : requests) {
            if (request.url.isEmpty() || hasSeparator(request.url)) {
                throw new GradleException("Invalid artifact URL: '" + request.url + "'");
            }
            if (payload.length() > 0) {
                payload.append('\n');
            }
            payload.append(request.url);
            if (request.sha256 != null) {
                payload.append('\t').append(request.sha256);
            }
        }
        String response = takeString(library.nc_fetch_many(handle, payload.toString()));
        if (response == null) {
            throw new GradleException("Native fetch failed");
        }
        String[] lines = response.split("\n", -1);
        if (lines.length != requests.size()) {
            throw new GradleException("Native fetch returned " + lines.length + " results for " + requests.size() + " requests");
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (String line : lines) {
            outcomes.add(Outcome.parse(line));
        }
        return outcomes;
    }

    Stats stats() {
        String text = takeString(library.nc_stats(handle));
        if (text == null) {
            return new Stats(0, 0, 0);
        }
        String[] parts = text.split("\t");
        return new Stats(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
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
