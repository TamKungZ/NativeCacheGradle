package me.tamkungz.nativecache.internal.setup;

import me.tamkungz.nativecache.NativeCacheExtension;
import me.tamkungz.nativecache.tasks.NativeFetchTask;
import me.tamkungz.nativecache.tasks.NativeStatusTask;
import org.gradle.api.Project;

public final class TaskSetup {
    private TaskSetup() {
    }

    public static void register(Project project, NativeCacheExtension extension) {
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
}
