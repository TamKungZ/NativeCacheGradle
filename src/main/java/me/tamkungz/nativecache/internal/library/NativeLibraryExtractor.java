package me.tamkungz.nativecache.internal.library;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

import org.gradle.api.GradleException;

final class NativeLibraryExtractor {
    private NativeLibraryExtractor() {
    }

    static File extract(File cacheRoot) {
        String resource = "/native/" + NativePlatform.classifier() + "/" + NativePlatform.libraryFileName();
        try (InputStream in = NativeLibraryExtractor.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new GradleException("native-cache: no bundled native library for " + NativePlatform.classifier()
                        + ". Build the plugin on this platform or set -D" + NativeLoader.OVERRIDE_PROPERTY + "=<path>.");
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
            File target = new File(cacheRoot, "lib/" + hex(digest.digest()).substring(0, 16) + "/" + NativePlatform.libraryFileName());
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
}
