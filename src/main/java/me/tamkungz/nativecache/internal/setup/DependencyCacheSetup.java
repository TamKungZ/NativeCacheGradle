package me.tamkungz.nativecache.internal.setup;

import java.io.File;

import me.tamkungz.nativecache.NativeCacheExtension;
import me.tamkungz.nativecache.internal.engine.NativeEngine;
import me.tamkungz.nativecache.internal.library.NativeRuntimeSource;
import me.tamkungz.nativecache.internal.repository.hook.TransportHook;
import org.gradle.api.internal.GradleInternal;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;

public final class DependencyCacheSetup {
    private DependencyCacheSetup() {
    }

    public static void install(Gradle gradle, NativeCacheExtension extension, File baseDir) {
        if (!EffectiveSettings.isActive(extension)) {
            return;
        }
        String cacheDir = EffectiveSettings.cacheDirectory(extension, baseDir);
        int concurrency = extension.getConcurrency();
        int mutableTtlHours = extension.getMutableTtlHours();
        int missingTtlMinutes = extension.getMissingTtlMinutes();
        int retentionDays = extension.getRetentionDays();
        int maxSizeMb = extension.getMaxSizeMb();
        boolean offline = extension.isOffline() || Boolean.getBoolean("nativecache.offline");
        boolean refresh = gradle.getStartParameter().isRefreshDependencies();
        ProviderFactory providers = ((GradleInternal) gradle).getServices().get(ProviderFactory.class);
        providers.of(NativeRuntimeSource.class, spec -> spec.getParameters().getCacheDir().set(cacheDir)).get();
        String service = "nativeCacheEngine" + System.identityHashCode(NativeEngine.class);
        Provider<NativeEngine> engine = gradle.getSharedServices().registerIfAbsent(service, NativeEngine.class, spec -> {
            spec.getParameters().getCacheDir().set(cacheDir);
            spec.getParameters().getConcurrency().set(concurrency);
            spec.getParameters().getMutableTtlHours().set(mutableTtlHours);
            spec.getParameters().getMissingTtlMinutes().set(missingTtlMinutes);
            spec.getParameters().getRetentionDays().set(retentionDays);
            spec.getParameters().getMaxSizeMb().set(maxSizeMb);
            spec.getParameters().getOffline().set(offline);
            spec.getParameters().getRefresh().set(refresh);
        });
        TransportHook.install(gradle, engine.get());
    }
}
