package dev.tamkungz.nativecache;

import java.io.File;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

public abstract class NativeEngine implements BuildService<NativeEngine.Params>, AutoCloseable {
    public interface Params extends BuildServiceParameters {
        Property<String> getCacheDir();

        Property<Integer> getConcurrency();
    }

    private static final Logger LOGGER = Logging.getLogger(NativeEngine.class);
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    private final Object lock = new Object();
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private boolean initialised;
    private NativeSession session;

    NativeSession.Outcome fetch(String url) {
        NativeSession active = session();
        if (active == null || consecutiveFailures.get() >= MAX_CONSECUTIVE_FAILURES) {
            return null;
        }
        try {
            NativeSession.Outcome outcome = active.fetchMany(Collections.singletonList(new NativeSession.Request(url, null))).get(0);
            if (outcome.kind == NativeSession.Kind.FAILED && !outcome.message.contains(": HTTP ")) {
                trip(outcome.message);
            } else {
                consecutiveFailures.set(0);
            }
            return outcome;
        } catch (RuntimeException e) {
            trip(e.toString());
            return null;
        }
    }

    private void trip(String reason) {
        int count = consecutiveFailures.incrementAndGet();
        LOGGER.debug("native cache failure {} of {}: {}", count, MAX_CONSECUTIVE_FAILURES, reason);
        if (count == MAX_CONSECUTIVE_FAILURES) {
            LOGGER.warn("native cache disabled for this build after repeated failures, falling back to Gradle's own downloads. Last error: {}", reason);
        }
    }

    private NativeSession session() {
        synchronized (lock) {
            if (!initialised) {
                initialised = true;
                try {
                    File root = new File(getParameters().getCacheDir().get());
                    NativeCacheLibrary library = NativeLoader.load(root);
                    session = new NativeSession(library, root, getParameters().getConcurrency().get());
                } catch (RuntimeException | LinkageError e) {
                    LOGGER.warn("native cache unavailable, falling back to Gradle's own downloads: {}", e.toString());
                }
            }
            return session;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (session == null) {
                return;
            }
            NativeSession.Stats stats = session.stats();
            if (stats.hits + stats.misses > 0) {
                LOGGER.lifecycle("native cache: {} served locally, {} downloaded ({} bytes)", stats.hits, stats.misses, stats.bytes);
            }
            session.close();
            session = null;
        }
    }
}
