package me.tamkungz.nativecache;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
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
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    @Input
    public abstract ListProperty<String> getArtifacts();

    @Internal
    public abstract DirectoryProperty getCacheDir();

    @Internal
    public abstract Property<Integer> getConcurrency();

    @TaskAction
    public void fetch() {
        List<NativeSession.Request> requests = new ArrayList<>();
        for (String entry : getArtifacts().get()) {
            requests.add(parse(entry));
        }
        if (requests.isEmpty()) {
            return;
        }

        File root = getCacheDir().get().getAsFile();
        NativeCacheLibrary library = NativeLoader.load(root);
        try (NativeSession session = new NativeSession(library, root, getConcurrency().get())) {
            List<NativeSession.Outcome> outcomes = session.fetchMany(requests);
            StringBuilder failures = new StringBuilder();
            int failed = 0;
            for (int i = 0; i < requests.size(); i++) {
                NativeSession.Outcome outcome = outcomes.get(i);
                if (outcome.kind == NativeSession.Kind.OK) {
                    getLogger().info("{} -> {}", requests.get(i).url, outcome.path);
                } else {
                    failed++;
                    failures.append("\n  ").append(requests.get(i).url).append(": ").append(outcome.message);
                }
            }
            NativeSession.Stats stats = session.stats();
            getLogger().lifecycle("native cache: " + stats.hits + " hits, " + stats.misses + " downloads, " + stats.bytes + " bytes");
            if (failed > 0) {
                throw new GradleException("Failed to fetch " + failed + " artifact(s):" + failures);
            }
        }
    }

    private static NativeSession.Request parse(String entry) {
        int cut = entry.lastIndexOf('#');
        if (cut >= 0) {
            if (!SHA256.matcher(entry.substring(cut + 1)).matches()) {
                throw new GradleException("native-cache: '" + entry + "' has a '#' that is not followed by a 64 character sha256");
            }
            return new NativeSession.Request(entry.substring(0, cut), entry.substring(cut + 1));
        }
        return new NativeSession.Request(entry, null);
    }
}
