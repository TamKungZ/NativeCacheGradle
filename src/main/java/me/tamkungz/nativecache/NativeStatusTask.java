package me.tamkungz.nativecache;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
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
            NativeSession.Usage usage = session.usage();
            getLogger().lifecycle("native cache  {}: {} entries, {} objects, {}", root, usage.entries, usage.objects, human(usage.bytes));
        }

        File modules = new File(getGradleUserHome().get().getAsFile(), "caches/modules-2");
        if (modules.isDirectory()) {
            long[] totals = measure(modules.toPath());
            getLogger().lifecycle("gradle cache {}: {} files, {}", modules, totals[0], human(totals[1]));
            getLogger().lifecycle("To clear Gradle's cache: run `gradle --stop`, then `native-cache clear-gradle --yes`.");
        } else {
            getLogger().lifecycle("gradle cache {}: none", modules);
        }
    }

    private static long[] measure(Path directory) throws IOException {
        long[] totals = new long[2];
        Files.walkFileTree(directory, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                totals[0]++;
                totals[1] += attributes.size();
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) {
                return FileVisitResult.CONTINUE;
            }
        });
        return totals;
    }

    private static String human(long bytes) {
        String[] units = {"B", "KB", "MB", "GB"};
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format("%.1f %s", value, units[unit]);
    }
}
