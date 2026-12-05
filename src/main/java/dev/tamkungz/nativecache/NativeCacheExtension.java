package dev.tamkungz.nativecache;

import java.io.File;

public class NativeCacheExtension {
    private File cacheDir = new File(System.getProperty("user.home"), ".native-cache");
    private int concurrency = 8;
    private boolean enabled = true;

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
}
