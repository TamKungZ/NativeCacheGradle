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
        final boolean head;
        final boolean revalidate;
        final boolean offline;
        final long maxAgeSeconds;
        final long missingTtlSeconds;
        final String authName;
        final String authValue;

        Request(String url, String sha256) {
            this(url, sha256, false, false, false, -1, 0, null, null);
        }

        Request(String url, String sha256, boolean head, boolean revalidate, boolean offline, long maxAgeSeconds,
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

        String line() {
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

    static final class Outcome {
        final Kind kind;
        final String path;
        final long size;
        final String source;
        final String etag;
        final String lastModified;
        final String contentType;
        final String message;

        private Outcome(Kind kind, String path, long size, String source, String etag, String lastModified,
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

        static Outcome parse(String line) {
            String[] parts = line.split("\t", -1);
            switch (parts[0]) {
                case "ok":
                    if (parts.length < 7) {
                        return new Outcome(Kind.FAILED, null, 0, "", "", "", "", "unexpected response from the native engine: " + line);
                    }
                    return new Outcome(Kind.OK, parts[1], Long.parseLong(parts[2]), parts[3], parts[4], parts[5], parts[6], null);
                case "miss":
                    return new Outcome(Kind.MISSING, null, 0, "", "", "", "", parts.length > 1 ? parts[1] : "");
                default:
                    return new Outcome(Kind.FAILED, null, 0, "", "", "", "", parts.length > 1 ? parts[1] : line);
            }
        }
    }

    static final class Stats {
        final long hits;
        final long misses;
        final long bytes;
        final long revalidated;

        Stats(long hits, long misses, long bytes, long revalidated) {
            this.hits = hits;
            this.misses = misses;
            this.bytes = bytes;
            this.revalidated = revalidated;
        }
    }

    static final class Usage {
        final long entries;
        final long objects;
        final long bytes;

        Usage(long entries, long objects, long bytes) {
            this.entries = entries;
            this.objects = objects;
            this.bytes = bytes;
        }
    }

    static final class Pruned {
        final long entries;
        final long objects;
        final long bytes;
        final long errors;

        Pruned(long entries, long objects, long bytes, long errors) {
            this.entries = entries;
            this.objects = objects;
            this.bytes = bytes;
            this.errors = errors;
        }
    }

    private final NativeCacheLibrary library;
    private final Pointer handle;

    NativeSession(NativeCacheLibrary library, File root, int concurrency) {
        this.library = library;
        this.handle = library.nc_open_with(root.getAbsolutePath(), concurrency, NetworkSettings.describe());
        if (handle == null) {
            String reason = takeString(library.nc_last_error());
            throw new GradleException("native-cache: " + (reason == null ? "could not open the cache at " + root : reason));
        }
    }

    List<Outcome> fetchMany(List<Request> requests) {
        StringBuilder payload = new StringBuilder();
        for (Request request : requests) {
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
        List<Outcome> outcomes = new ArrayList<>();
        for (String line : lines) {
            outcomes.add(Outcome.parse(line));
        }
        return outcomes;
    }

    void put(String key, File source) {
        if (library.nc_put(handle, key, source.getAbsolutePath()) != 0) {
            throw new GradleException("native-cache: " + takeString(library.nc_last_error()));
        }
    }

    String get(String key) {
        return takeString(library.nc_get(handle, key));
    }

    Stats stats() {
        String[] parts = split(takeString(library.nc_stats(handle)), 4);
        return new Stats(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]), Long.parseLong(parts[3]));
    }

    Usage usage() {
        String[] parts = split(takeString(library.nc_usage(handle)), 3);
        return new Usage(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
    }

    Pruned prune(long maxAgeSeconds, long maxBytes) {
        String[] parts = split(takeString(library.nc_prune(handle, Math.max(0, maxAgeSeconds), Math.max(0, maxBytes))), 4);
        return new Pruned(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]), Long.parseLong(parts[3]));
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
