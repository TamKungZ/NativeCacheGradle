package me.tamkungz.nativecache;

import me.tamkungz.nativecache.internal.setup.BuildCacheSetup;
import me.tamkungz.nativecache.internal.setup.DependencyCacheSetup;
import me.tamkungz.nativecache.internal.setup.TaskSetup;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.initialization.Settings;
import org.gradle.api.invocation.Gradle;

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
            throw new GradleException("me.tamkungz.nativecache can only be applied to settings, projects or from an init script");
        }
    }

    private void applyToGradle(Gradle gradle) {
        NativeCacheExtension extension = new NativeCacheExtension();
        gradle.beforeSettings(settings -> DependencyCacheSetup.install(settings.getGradle(), extension, settings.getSettingsDir()));
        gradle.settingsEvaluated(settings -> BuildCacheSetup.apply(settings, extension));
    }

    private void applyToSettings(Settings settings) {
        NativeCacheExtension extension = settings.getExtensions().create("nativeCache", NativeCacheExtension.class);
        settings.getGradle().settingsEvaluated(evaluated -> {
            DependencyCacheSetup.install(evaluated.getGradle(), extension, evaluated.getSettingsDir());
            BuildCacheSetup.apply(evaluated, extension);
        });
        settings.getGradle().rootProject(root -> TaskSetup.register(root, extension));
    }

    private void applyToProject(Project project) {
        NativeCacheExtension extension = project.getExtensions().create("nativeCache", NativeCacheExtension.class);
        TaskSetup.register(project, extension);
        project.afterEvaluate(evaluated -> DependencyCacheSetup.install(evaluated.getGradle(), extension, evaluated.getProjectDir()));
    }
}
