package me.tamkungz.nativecache.internal.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

final class NativePlatform {
    private NativePlatform() {
    }

    private static String osName() {
        return osName(System.getProperty("os.name"));
    }

    private static String osName(String property) {
        String os = property.toLowerCase(Locale.ROOT);
        if (os.contains("mac") || os.contains("darwin")) {
            return "macos";
        }
        if (os.contains("win")) {
            return "windows";
        }
        return "linux";
    }

    static String classifier() {
        String os = osName();
        return classifier(System.getProperty("os.name"), System.getProperty("os.arch"), os.equals("linux") && isMusl());
    }

    static String classifier(String osProperty, String archProperty, boolean musl) {
        String os = osName(osProperty);
        if (musl && os.equals("linux")) {
            os = "linux-musl";
        }
        return os + "-" + architecture(archProperty);
    }

    private static String architecture(String property) {
        String arch = property.toLowerCase(Locale.ROOT);
        switch (arch) {
            case "amd64":
            case "x86_64":
                return "x86_64";
            case "aarch64":
            case "arm64":
                return "aarch64";
            default:
                return arch;
        }
    }

    private static boolean isMusl() {
        try {
            List<String> maps = Files.readAllLines(Paths.get("/proc/self/maps"), StandardCharsets.ISO_8859_1);
            for (String line : maps) {
                if (line.contains("ld-musl") || line.contains("libc.musl")) {
                    return true;
                }
            }
        } catch (IOException unreadable) {
            return false;
        }
        return false;
    }

    static String libraryFileName() {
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
