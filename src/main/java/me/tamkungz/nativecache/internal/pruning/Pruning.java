package me.tamkungz.nativecache.internal.pruning;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import me.tamkungz.nativecache.internal.session.NativeSession;
import me.tamkungz.nativecache.internal.session.PruneResult;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

public final class Pruning {
    private static final Logger LOGGER = Logging.getLogger(Pruning.class);
    private static final long PRUNE_INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(24);

    private Pruning() {
    }

    public static void ifDue(NativeSession session, File root, int retentionDays, int maxSizeMb) {
        File marker = new File(root, "last-prune");
        if (System.currentTimeMillis() - marker.lastModified() < PRUNE_INTERVAL_MILLIS) {
            return;
        }
        try {
            long maxAge = TimeUnit.DAYS.toSeconds(retentionDays);
            long maxBytes = maxSizeMb * 1024L * 1024L;
            PruneResult pruned = session.prune(maxAge, maxBytes);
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
