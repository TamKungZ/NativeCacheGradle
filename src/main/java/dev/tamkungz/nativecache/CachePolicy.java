package dev.tamkungz.nativecache;

import java.net.URI;
import java.util.Locale;

final class CachePolicy {
    private static final String[] IMMUTABLE_SUFFIXES = {
        ".jar", ".pom", ".module", ".aar", ".zip", ".war", ".klib", ".asc", ".md5", ".sha1", ".sha256", ".sha512"
    };

    final long mutableTtlSeconds;
    final long missingTtlSeconds;
    final boolean offline;
    final boolean refresh;

    CachePolicy(long mutableTtlSeconds, long missingTtlSeconds, boolean offline, boolean refresh) {
        this.mutableTtlSeconds = mutableTtlSeconds;
        this.missingTtlSeconds = missingTtlSeconds;
        this.offline = offline;
        this.refresh = refresh;
    }

    static boolean isImmutable(URI uri) {
        String path = uri.getPath();
        if (path == null || uri.getQuery() != null) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("snapshot")) {
            return false;
        }
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (name.startsWith("maven-metadata")) {
            return false;
        }
        for (String suffix : IMMUTABLE_SUFFIXES) {
            if (name.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    NativeSession.Request request(URI uri, boolean revalidate, boolean head, String[] auth) {
        return new NativeSession.Request(
                uri.toString(),
                null,
                head,
                revalidate || refresh,
                offline,
                isImmutable(uri) ? -1 : mutableTtlSeconds,
                missingTtlSeconds,
                auth == null ? null : auth[0],
                auth == null ? null : auth[1]);
    }
}
