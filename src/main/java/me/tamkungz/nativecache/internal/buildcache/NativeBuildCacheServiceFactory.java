package me.tamkungz.nativecache.internal.buildcache;

import java.io.File;

import me.tamkungz.nativecache.buildcache.NativeBuildCache;
import me.tamkungz.nativecache.internal.library.NativeLoader;
import me.tamkungz.nativecache.internal.session.NativeSession;
import org.gradle.caching.BuildCacheService;
import org.gradle.caching.BuildCacheServiceFactory;

public class NativeBuildCacheServiceFactory implements BuildCacheServiceFactory<NativeBuildCache> {
    @Override
    public BuildCacheService createBuildCacheService(NativeBuildCache configuration, Describer describer) {
        File root = new File(configuration.getCacheDir());
        describer.type("native-cache").config("location", root.getAbsolutePath());
        return new NativeBuildCacheService(new NativeSession(NativeLoader.load(root), root, 1), root,
                configuration.getRetentionDays(), configuration.getMaxSizeMb());
    }
}
