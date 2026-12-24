package me.tamkungz.nativecache.internal.setup;

import java.io.File;

import me.tamkungz.nativecache.NativeCacheExtension;

final class EffectiveSettings {
    private EffectiveSettings() {
    }

    static boolean isActive(NativeCacheExtension extension) {
        return extension.isEnabled() && !Boolean.getBoolean("nativecache.disable");
    }

    static String cacheDirectory(NativeCacheExtension extension, File baseDir) {
        File configured = extension.getCacheDir();
        return (configured.isAbsolute() ? configured : new File(baseDir, configured.getPath())).getAbsolutePath();
    }
}
