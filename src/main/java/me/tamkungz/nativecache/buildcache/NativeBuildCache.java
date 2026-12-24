package me.tamkungz.nativecache.buildcache;

import org.gradle.caching.configuration.AbstractBuildCache;

public class NativeBuildCache extends AbstractBuildCache {
    private String cacheDir;
    private int retentionDays = 90;
    private int maxSizeMb;

    public String getCacheDir() {
        return cacheDir;
    }

    public void setCacheDir(String cacheDir) {
        this.cacheDir = cacheDir;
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
}
