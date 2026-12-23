package dev.tamkungz.nativecache;

import com.sun.jna.Library;
import com.sun.jna.Native;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.gradle.api.GradleException;

final class NativeLoader {
    static final String OVERRIDE_PROPERTY = "nativecache.lib";

    private NativeLoader() {
    }

    private static final Map<String, NativeCacheLibrary> LOADED = new ConcurrentHashMap<>();

    static NativeCacheLibrary load(File cacheRoot) {
        String override = System.getProperty(OVERRIDE_PROPERTY);
        return LOADED.computeIfAbsent(cacheRoot.getAbsolutePath() + '\n' + override, key -> open(cacheRoot, override));
    }

    private static NativeCacheLibrary open(File cacheRoot, String override) {
        String path = override != null ? override : extract(cacheRoot).getAbsolutePath();
        return Native.load(path, NativeCacheLibrary.class,
                Collections.singletonMap(Library.OPTION_STRING_ENCODING, "UTF-8"));
    }

    private static File extract(File cacheRoot) {
        String resource = "/native/" + platform() + "/" + libraryFileName();
        try (InputStream in = NativeLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new GradleException("native-cache: no bundled native library for " + platform()
                        + ". Build the plugin on this platform or set -D" + OVERRIDE_PROPERTY + "=<path>.");
            }
            File staging = new File(cacheRoot, "lib/staging");
            if (!staging.isDirectory() && !staging.mkdirs()) {
                throw new GradleException("native-cache: cannot create " + staging);
            }
            File tmp = new File(staging, UUID.randomUUID() + ".tmp");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream hashing = new DigestInputStream(in, digest)) {
                Files.copy(hashing, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            File target = new File(cacheRoot, "lib/" + hex(digest.digest()).substring(0, 16) + "/" + libraryFileName());
            if (target.isFile()) {
                Files.delete(tmp.toPath());
                return target;
            }
            if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs()) {
                throw new GradleException("native-cache: cannot create " + target.getParentFile());
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                if (!target.isFile()) {
                    throw e;
                }
                Files.delete(tmp.toPath());
            }
            return target;
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new GradleException("native-cache: cannot extract the native library: " + e, e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    private static String osName() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "macos";
        }
        return "linux";
    }

    private static String platform() {
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        boolean arm = arch.equals("aarch64") || arch.equals("arm64");
        return osName() + "-" + (arm ? "aarch64" : "x86_64");
    }

    private static String libraryFileName() {
        switch (osName()) {
            case "windows":
                return "native_cache.dll";
            case "macos":
                return "libnative_cache.dylib";
            default:
                return "libnative_cache.so";
        }
    }
}
