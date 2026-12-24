package me.tamkungz.nativecache.internal.library;

import java.util.Locale;

final class NativePlatform {
    private NativePlatform() {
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

    static String classifier() {
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        boolean arm = arch.equals("aarch64") || arch.equals("arm64");
        return osName() + "-" + (arm ? "aarch64" : "x86_64");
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
