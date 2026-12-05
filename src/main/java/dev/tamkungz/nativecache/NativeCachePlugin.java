package dev.tamkungz.nativecache;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.initialization.Settings;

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
        settings.getExtensions().create("nativeCache", NativeCacheExtension.class);
    }

    private void applyToProject(Project project) {
        NativeCacheExtension extension = project.getExtensions().create("nativeCache", NativeCacheExtension.class);
        project.getTasks().register("nativeFetch", NativeFetchTask.class, task -> {
            task.setGroup("native cache");
            task.setDescription("Downloads the listed artifacts into the native content-addressed cache.");
            task.getCacheDir().set(project.getLayout().dir(project.provider(extension::getCacheDir)));
            task.getConcurrency().set(project.provider(extension::getConcurrency));
        });
    }
}
