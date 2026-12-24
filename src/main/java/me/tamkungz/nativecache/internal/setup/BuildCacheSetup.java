package me.tamkungz.nativecache.internal.setup;

import me.tamkungz.nativecache.NativeCacheExtension;
import me.tamkungz.nativecache.buildcache.NativeBuildCache;
import me.tamkungz.nativecache.internal.buildcache.NativeBuildCacheServiceFactory;
import org.gradle.StartParameter;
import org.gradle.api.initialization.Settings;
import org.gradle.caching.configuration.BuildCacheConfiguration;

public final class BuildCacheSetup {
    private BuildCacheSetup() {
    }

    public static void apply(Settings settings, NativeCacheExtension extension) {
        StartParameter start = settings.getGradle().getStartParameter();
        BuildCacheConfiguration buildCache = settings.getBuildCache();
        if (!EffectiveSettings.isActive(extension) || !extension.isBuildCache()
                || !start.isBuildCacheEnabled() || start.isOffline() || settings.getGradle().getParent() != null
                || buildCache.getRemote() != null || !buildCache.getLocal().isEnabled()
                || buildCache.getLocal().getDirectory() != null) {
            return;
        }
        String cacheDir = EffectiveSettings.cacheDirectory(extension, settings.getSettingsDir());
        buildCache.registerBuildCacheService(NativeBuildCache.class, NativeBuildCacheServiceFactory.class);
        boolean push = buildCache.getLocal().isPush();
        buildCache.getLocal().setEnabled(false);
        buildCache.remote(NativeBuildCache.class, cache -> {
            cache.setPush(push);
            cache.setCacheDir(cacheDir);
            cache.setRetentionDays(extension.getRetentionDays());
            cache.setMaxSizeMb(extension.getMaxSizeMb());
        });
    }
}
