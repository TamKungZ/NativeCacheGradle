package me.tamkungz.nativecache.internal.task;

import java.util.regex.Pattern;

import me.tamkungz.nativecache.internal.session.FetchRequest;
import org.gradle.api.GradleException;

public final class ArtifactEntry {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    private ArtifactEntry() {
    }

    public static FetchRequest parse(String entry) {
        int cut = entry.lastIndexOf('#');
        if (cut >= 0) {
            if (!SHA256.matcher(entry.substring(cut + 1)).matches()) {
                throw new GradleException("native-cache: '" + entry + "' has a '#' that is not followed by a 64 character sha256");
            }
            return new FetchRequest(entry.substring(0, cut), entry.substring(cut + 1));
        }
        return new FetchRequest(entry, null);
    }
}
