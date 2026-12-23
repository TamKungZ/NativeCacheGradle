package dev.tamkungz.nativecache;

import org.gradle.caching.configuration.AbstractBuildCache;

public class NativeBuildCache extends AbstractBuildCache {
    private String cacheDir;

    public String getCacheDir() {
        return cacheDir;
    }

    public void setCacheDir(String cacheDir) {
        this.cacheDir = cacheDir;
    }
}
