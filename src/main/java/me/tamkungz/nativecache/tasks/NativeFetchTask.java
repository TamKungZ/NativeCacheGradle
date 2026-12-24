package me.tamkungz.nativecache.tasks;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import me.tamkungz.nativecache.internal.library.NativeCacheLibrary;
import me.tamkungz.nativecache.internal.library.NativeLoader;
import me.tamkungz.nativecache.internal.session.FetchOutcome;
import me.tamkungz.nativecache.internal.session.FetchRequest;
import me.tamkungz.nativecache.internal.session.NativeSession;
import me.tamkungz.nativecache.internal.session.SessionStats;
import me.tamkungz.nativecache.internal.task.ArtifactEntry;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Downloads into the native cache, which lies outside the task outputs")
public abstract class NativeFetchTask extends DefaultTask {
    @Input
    public abstract ListProperty<String> getArtifacts();

    @Internal
    public abstract DirectoryProperty getCacheDir();

    @Internal
    public abstract Property<Integer> getConcurrency();

    @TaskAction
    public void fetch() {
        List<FetchRequest> requests = new ArrayList<>();
        for (String entry : getArtifacts().get()) {
            requests.add(ArtifactEntry.parse(entry));
        }
        if (requests.isEmpty()) {
            return;
        }

        File root = getCacheDir().get().getAsFile();
        NativeCacheLibrary library = NativeLoader.load(root);
        try (NativeSession session = new NativeSession(library, root, getConcurrency().get())) {
            List<FetchOutcome> outcomes = session.fetchMany(requests);
            StringBuilder failures = new StringBuilder();
            int failed = 0;
            for (int i = 0; i < requests.size(); i++) {
                FetchOutcome outcome = outcomes.get(i);
                if (outcome.kind == FetchOutcome.Kind.OK) {
                    getLogger().info("{} -> {}", requests.get(i).url, outcome.path);
                } else {
                    failed++;
                    failures.append("\n  ").append(requests.get(i).url).append(": ").append(outcome.message);
                }
            }
            SessionStats stats = session.stats();
            getLogger().lifecycle("native cache: " + stats.hits + " hits, " + stats.misses + " downloads, " + stats.bytes + " bytes");
            if (failed > 0) {
                throw new GradleException("Failed to fetch " + failed + " artifact(s):" + failures);
            }
        }
    }
}
