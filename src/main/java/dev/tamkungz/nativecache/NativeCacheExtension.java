package dev.tamkungz.nativecache;

import java.io.File;
import java.util.Locale;

public class NativeCacheExtension {
    private File cacheDir = new File(System.getProperty("nativecache.cacheDir",
            new File(System.getProperty("user.home"), ".native-cache").getPath()));
    private int concurrency = 8;
    private boolean enabled = true;
    private int mutableTtlHours = Integer.getInteger("nativecache.mutableTtlHours", 24);
    private int missingTtlMinutes = Integer.getInteger("nativecache.missingTtlMinutes", 60);
    private int retentionDays = Integer.getInteger("nativecache.retentionDays", 90);
    private boolean buildCache = !"false".equalsIgnoreCase(System.getProperty("nativecache.buildCache"));
    private int maxSizeMb = Integer.getInteger("nativecache.maxSizeMb", 0);
    private boolean offline = false;

    public File getCacheDir() {
        return cacheDir;
    }

    public void setCacheDir(File cacheDir) {
        this.cacheDir = cacheDir;
    }

    public void setCacheDir(String path) {
        this.cacheDir = new File(path);
    }

    public int getConcurrency() {
        return concurrency;
    }

    public void setConcurrency(int concurrency) {
        this.concurrency = concurrency;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getMode() {
        return "native-only";
    }

    public void setMode(String mode) {
        String normalised = mode.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (!normalised.equals("native-only")) {
            throw new IllegalArgumentException("native-cache has a single mode, 'native-only', and no fallback to Gradle's own downloads, so mode '"
                    + mode + "' does not exist. Use nativeCache { enabled = false } to leave a build to Gradle.");
        }
    }

    public int getMutableTtlHours() {
        return mutableTtlHours;
    }

    public void setMutableTtlHours(int mutableTtlHours) {
        this.mutableTtlHours = mutableTtlHours;
    }

    public int getMissingTtlMinutes() {
        return missingTtlMinutes;
    }

    public void setMissingTtlMinutes(int missingTtlMinutes) {
        this.missingTtlMinutes = missingTtlMinutes;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public int getMaxSizeMb() {
        return maxSizeMb;
    }

    public void setMaxSizeMb(int maxSizeMb) {
        this.maxSizeMb = maxSizeMb;
    }

    public boolean isOffline() {
        return offline;
    }

    public void setOffline(boolean offline) {
        this.offline = offline;
    }

    public boolean isBuildCache() {
        return buildCache;
    }

    public void setBuildCache(boolean buildCache) {
        this.buildCache = buildCache;
    }
}
