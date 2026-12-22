package dev.tamkungz.nativecache;

import java.io.File;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.initialization.Settings;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.provider.Provider;

public class NativeCachePlugin implements Plugin<Object> {
    @Override
    public void apply(Object target) {
        if (target instanceof Settings) {
            applyToSettings((Settings) target);
        } else if (target instanceof Project) {
            applyToProject((Project) target);
        } else {
            throw new GradleException("dev.tamkungz.nativecache can only be applied to settings or projects");
        }
    }

    private void applyToSettings(Settings settings) {
        NativeCacheExtension extension = settings.getExtensions().create("nativeCache", NativeCacheExtension.class);
        settings.getGradle().settingsEvaluated(evaluated -> install(evaluated.getGradle(), extension, evaluated.getSettingsDir()));
        settings.getGradle().rootProject(root -> registerTasks(root, extension));
    }

    private void applyToProject(Project project) {
        NativeCacheExtension extension = project.getExtensions().create("nativeCache", NativeCacheExtension.class);
        registerTasks(project, extension);
        project.afterEvaluate(evaluated -> install(evaluated.getGradle(), extension, evaluated.getProjectDir()));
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
        String proxy = TransportHook.proxySetting();
        if (proxy != null) {
            throw new GradleException("native-cache: an HTTP proxy is configured (" + proxy + ") and the native engine cannot use proxies. "
                    + "There is no fallback to Gradle's own downloads. Remove the proxy settings or set nativeCache { enabled = false }.");
        }
        File configured = extension.getCacheDir();
        String cacheDir = (configured.isAbsolute() ? configured : new File(baseDir, configured.getPath())).getAbsolutePath();
        int concurrency = extension.getConcurrency();
        int mutableTtlHours = extension.getMutableTtlHours();
        int missingTtlMinutes = extension.getMissingTtlMinutes();
        int retentionDays = extension.getRetentionDays();
        int maxSizeMb = extension.getMaxSizeMb();
        boolean offline = extension.isOffline() || Boolean.getBoolean("nativecache.offline");
        boolean refresh = gradle.getStartParameter().isRefreshDependencies();
        Provider<NativeEngine> engine = gradle.getSharedServices().registerIfAbsent("nativeCacheEngine", NativeEngine.class, spec -> {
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
