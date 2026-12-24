package me.tamkungz.nativecache.internal.library;

import java.io.File;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.jna.Library;
import com.sun.jna.Native;

public final class NativeLoader {
    public static final String OVERRIDE_PROPERTY = "nativecache.lib";

    private NativeLoader() {
    }

    private static final Map<String, NativeCacheLibrary> LOADED = new ConcurrentHashMap<>();

    public static NativeCacheLibrary load(File cacheRoot) {
        String override = System.getProperty(OVERRIDE_PROPERTY);
        return LOADED.computeIfAbsent(cacheRoot.getAbsolutePath() + '\n' + override, key -> open(cacheRoot, override));
    }

    private static NativeCacheLibrary open(File cacheRoot, String override) {
        String path = override != null ? override : NativeLibraryExtractor.extract(cacheRoot).getAbsolutePath();
        return Native.load(path, NativeCacheLibrary.class,
                Collections.singletonMap(Library.OPTION_STRING_ENCODING, "UTF-8"));
    }
}
