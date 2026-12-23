package dev.tamkungz.nativecache;

import java.io.File;
import org.gradle.StartParameter;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.internal.GradleInternal;
import org.gradle.api.initialization.Settings;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.caching.configuration.BuildCacheConfiguration;

public class NativeCachePlugin implements Plugin<Object> {
    @Override
    public void apply(Object target) {
        if (target instanceof Settings) {
            applyToSettings((Settings) target);
        } else if (target instanceof Project) {
            applyToProject((Project) target);
        } else if (target instanceof Gradle) {
            applyToGradle((Gradle) target);
        } else {
            throw new GradleException("dev.tamkungz.nativecache can only be applied to settings, projects or from an init script");
        }
    }

    private void applyToGradle(Gradle gradle) {
        NativeCacheExtension extension = new NativeCacheExtension();
        gradle.beforeSettings(settings -> install(settings.getGradle(), extension, settings.getSettingsDir()));
        gradle.settingsEvaluated(settings -> useAsBuildCache(settings, extension));
    }

    private void applyToSettings(Settings settings) {
        NativeCacheExtension extension = settings.getExtensions().create("nativeCache", NativeCacheExtension.class);
        settings.getGradle().settingsEvaluated(evaluated -> {
            install(evaluated.getGradle(), extension, evaluated.getSettingsDir());
            useAsBuildCache(evaluated, extension);
        });
        settings.getGradle().rootProject(root -> registerTasks(root, extension));
    }

    private void applyToProject(Project project) {
        NativeCacheExtension extension = project.getExtensions().create("nativeCache", NativeCacheExtension.class);
        registerTasks(project, extension);
        project.afterEvaluate(evaluated -> install(evaluated.getGradle(), extension, evaluated.getProjectDir()));
    }

    private static void useAsBuildCache(Settings settings, NativeCacheExtension extension) {
        StartParameter start = settings.getGradle().getStartParameter();
        BuildCacheConfiguration buildCache = settings.getBuildCache();
        if (!extension.isEnabled() || !extension.isBuildCache() || Boolean.getBoolean("nativecache.disable")
                || !start.isBuildCacheEnabled() || start.isOffline() || settings.getGradle().getParent() != null
                || buildCache.getRemote() != null || !buildCache.getLocal().isEnabled()
                || buildCache.getLocal().getDirectory() != null) {
            return;
        }
        String cacheDir = resolve(extension, settings.getSettingsDir());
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

    private static String resolve(NativeCacheExtension extension, File baseDir) {
        File configured = extension.getCacheDir();
        return (configured.isAbsolute() ? configured : new File(baseDir, configured.getPath())).getAbsolutePath();
    }

    private static void registerTasks(Project project, NativeCacheExtension extension) {
        if (project.getTasks().getNames().contains("nativeFetch")) {
            return;
        }
        project.getTasks().register("nativeFetch", NativeFetchTask.class, task -> {
            task.setGroup("native cache");
            task.setDescription("Downloads the listed artifacts into the native content-addressed cache.");
            task.getCacheDir().set(project.getLayout().dir(project.provider(extension::getCacheDir)));
            task.getConcurrency().set(project.provider(extension::getConcurrency));
        });
        project.getTasks().register("nativeCacheStatus", NativeStatusTask.class, task -> {
            task.setGroup("native cache");
            task.setDescription("Shows the size of the native cache and of Gradle's own dependency cache.");
            task.getCacheDir().set(project.getLayout().dir(project.provider(extension::getCacheDir)));
            task.getGradleUserHome().set(project.getLayout().dir(project.provider(() -> project.getGradle().getGradleUserHomeDir())));
        });
    }

    private static void install(Gradle gradle, NativeCacheExtension extension, File baseDir) {
        if (!extension.isEnabled() || Boolean.getBoolean("nativecache.disable")) {
            return;
        }
        String cacheDir = resolve(extension, baseDir);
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
