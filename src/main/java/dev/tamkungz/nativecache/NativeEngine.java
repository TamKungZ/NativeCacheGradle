package dev.tamkungz.nativecache;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

public abstract class NativeEngine implements BuildService<NativeEngine.Params>, AutoCloseable {
    public interface Params extends BuildServiceParameters {
        Property<String> getCacheDir();

        Property<Integer> getConcurrency();

        Property<Integer> getMutableTtlHours();

        Property<Integer> getMissingTtlMinutes();

        Property<Integer> getRetentionDays();

        Property<Integer> getMaxSizeMb();

        Property<Boolean> getOffline();

        Property<Boolean> getRefresh();
    }

    private static final Logger LOGGER = Logging.getLogger(NativeEngine.class);
    private static final long PRUNE_INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(24);

    private final Object lock = new Object();
    private volatile CachePolicy policy;
    private boolean initialised;
    private boolean closed;
    private NativeSession session;
    private GradleException startFailure;

    CachePolicy policy() {
        CachePolicy current = policy;
        if (current == null) {
            Params p = getParameters();
            current = new CachePolicy(
                    TimeUnit.HOURS.toSeconds(p.getMutableTtlHours().get()),
                    TimeUnit.MINUTES.toSeconds(p.getMissingTtlMinutes().get()),
                    p.getOffline().get(),
                    p.getRefresh().get());
            policy = current;
        }
        return current;
    }

    NativeSession.Outcome fetch(NativeSession.Request request) {
        synchronized (lock) {
            if (closed) {
                try (NativeSession late = open()) {
                    return late.fetchMany(Collections.singletonList(request)).get(0);
                }
            }
        }
        return session().fetchMany(Collections.singletonList(request)).get(0);
    }

    private NativeSession open() {
        File root = new File(getParameters().getCacheDir().get());
        return new NativeSession(NativeLoader.load(root), root, getParameters().getConcurrency().get());
    }

    private NativeSession session() {
        synchronized (lock) {
            if (!initialised) {
                initialised = true;
                try {
                    session = open();
                } catch (GradleException e) {
                    startFailure = e;
                } catch (RuntimeException | LinkageError e) {
                    startFailure = new GradleException("native-cache: cannot start the native engine: " + e, e);
                }
            }
            if (startFailure != null) {
                throw startFailure;
            }
            return session;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            closed = true;
            if (session == null) {
                return;
            }
            NativeSession.Stats stats = session.stats();
            if (stats.hits + stats.misses > 0) {
                LOGGER.lifecycle("native cache: {} served locally ({} revalidated), {} downloaded ({} bytes)",
                        stats.hits, stats.revalidated, stats.misses, stats.bytes);
            }
            pruneIfDue();
            session.close();
            session = null;
        }
    }

    private void pruneIfDue() {
        File root = new File(getParameters().getCacheDir().get());
        File marker = new File(root, "last-prune");
        if (System.currentTimeMillis() - marker.lastModified() < PRUNE_INTERVAL_MILLIS) {
            return;
        }
        try {
            long maxAge = TimeUnit.DAYS.toSeconds(getParameters().getRetentionDays().get());
            long maxBytes = getParameters().getMaxSizeMb().get() * 1024L * 1024L;
            NativeSession.Pruned pruned = session.prune(maxAge, maxBytes);
            if (pruned.entries + pruned.objects > 0) {
                LOGGER.lifecycle("native cache: pruned {} entries and {} objects ({} bytes)", pruned.entries, pruned.objects, pruned.bytes);
            }
            if (pruned.errors > 0) {
                LOGGER.warn("native-cache: {} files in {} could not be removed while pruning", pruned.errors, root);
            }
            if (!marker.exists() && !marker.createNewFile()) {
                LOGGER.warn("native-cache: cannot create {}, pruning will run again on the next build", marker);
            } else if (!marker.setLastModified(System.currentTimeMillis())) {
                LOGGER.warn("native-cache: cannot update {}, pruning will run again on the next build", marker);
            }
        } catch (RuntimeException | IOException e) {
            LOGGER.warn("native-cache: pruning {} failed: {}", root, e.toString());
        }
    }
}
