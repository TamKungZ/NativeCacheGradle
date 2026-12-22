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
        return session().fetchMany(Collections.singletonList(request)).get(0);
    }

    private NativeSession session() {
        synchronized (lock) {
            if (closed) {
                throw new GradleException("native-cache: a request arrived after the build finished and the native engine was shut down");
            }
            if (!initialised) {
                initialised = true;
                try {
                    File root = new File(getParameters().getCacheDir().get());
                    NativeCacheLibrary library = NativeLoader.load(root);
                    session = new NativeSession(library, root, getParameters().getConcurrency().get());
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
            session.close();
            session = null;
        }
    }
}
