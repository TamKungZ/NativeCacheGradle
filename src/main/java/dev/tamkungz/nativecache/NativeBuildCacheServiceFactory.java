package dev.tamkungz.nativecache;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.caching.BuildCacheEntryReader;
import org.gradle.caching.BuildCacheEntryWriter;
import org.gradle.caching.BuildCacheException;
import org.gradle.caching.BuildCacheKey;
import org.gradle.caching.BuildCacheService;
import org.gradle.caching.BuildCacheServiceFactory;

public class NativeBuildCacheServiceFactory implements BuildCacheServiceFactory<NativeBuildCache> {
    private static final Logger LOGGER = Logging.getLogger(NativeBuildCacheServiceFactory.class);

    @Override
    public BuildCacheService createBuildCacheService(NativeBuildCache configuration, Describer describer) {
        File root = new File(configuration.getCacheDir());
        describer.type("native-cache").config("location", root.getAbsolutePath());
        return new Service(new NativeSession(NativeLoader.load(root), root, 1), root,
                configuration.getRetentionDays(), configuration.getMaxSizeMb());
    }

    private static final class Service implements BuildCacheService {
        private final NativeSession session;
        private final File root;
        private final File tmp;
        private final int retentionDays;
        private final int maxSizeMb;
        private final AtomicInteger loaded = new AtomicInteger();
        private final AtomicInteger stored = new AtomicInteger();

        Service(NativeSession session, File root, int retentionDays, int maxSizeMb) {
            this.session = session;
            this.root = root;
            this.tmp = new File(root, "tmp");
            this.retentionDays = retentionDays;
            this.maxSizeMb = maxSizeMb;
        }

        private static String name(BuildCacheKey key) {
            return "build-cache:" + key.getHashCode();
        }

        @Override
        public boolean load(BuildCacheKey key, BuildCacheEntryReader reader) {
            String path = session.get(name(key));
            if (path == null) {
                return false;
            }
            try (InputStream in = new FileInputStream(path)) {
                reader.readFrom(in);
            } catch (IOException e) {
                throw new BuildCacheException("native-cache: cannot read " + path, e);
            }
            loaded.incrementAndGet();
            return true;
        }

        @Override
        public void store(BuildCacheKey key, BuildCacheEntryWriter writer) {
            File incoming = null;
            try {
                Files.createDirectories(tmp.toPath());
                incoming = File.createTempFile("output-", ".tmp", tmp);
                try (OutputStream out = new FileOutputStream(incoming)) {
                    writer.writeTo(out);
                }
                session.put(name(key), incoming);
                stored.incrementAndGet();
            } catch (IOException | GradleException e) {
                throw new BuildCacheException("native-cache: cannot store build output: " + e.getMessage(), e);
            } finally {
                if (incoming != null && incoming.exists() && !incoming.delete()) {
                    LOGGER.warn("native-cache: cannot remove {}", incoming);
                }
            }
        }

        @Override
        public void close() {
            if (loaded.get() + stored.get() > 0) {
                LOGGER.lifecycle("native build cache: {} task outputs restored, {} stored", loaded.get(), stored.get());
            }
            Pruning.ifDue(session, root, retentionDays, maxSizeMb);
            session.close();
        }
    }
}
