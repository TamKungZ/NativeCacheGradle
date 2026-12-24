package me.tamkungz.nativecache.tasks;

import java.io.File;
import java.io.IOException;

import me.tamkungz.nativecache.internal.library.NativeCacheLibrary;
import me.tamkungz.nativecache.internal.library.NativeLoader;
import me.tamkungz.nativecache.internal.session.CacheUsage;
import me.tamkungz.nativecache.internal.session.NativeSession;
import me.tamkungz.nativecache.internal.task.ByteSize;
import me.tamkungz.nativecache.internal.task.DirectorySize;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Only reports the current size of the caches")
public abstract class NativeStatusTask extends DefaultTask {
    @Internal
    public abstract DirectoryProperty getCacheDir();

    @Internal
    public abstract DirectoryProperty getGradleUserHome();

    @TaskAction
    public void report() throws IOException {
        File root = getCacheDir().get().getAsFile();
        NativeCacheLibrary library = NativeLoader.load(root);
        try (NativeSession session = new NativeSession(library, root, 1)) {
            CacheUsage usage = session.usage();
            getLogger().lifecycle("native cache  {}: {} entries, {} objects, {}", root, usage.entries, usage.objects, ByteSize.format(usage.bytes));
        }

        File modules = new File(getGradleUserHome().get().getAsFile(), "caches/modules-2");
        if (modules.isDirectory()) {
            long[] totals = DirectorySize.measure(modules.toPath());
            getLogger().lifecycle("gradle cache {}: {} files, {}", modules, totals[0], ByteSize.format(totals[1]));
            getLogger().lifecycle("To clear Gradle's cache: run `gradle --stop`, then `native-cache clear-gradle --yes`.");
        } else {
            getLogger().lifecycle("gradle cache {}: none", modules);
        }
    }
}
