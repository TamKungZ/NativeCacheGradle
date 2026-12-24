package me.tamkungz.nativecache.internal.library;

import java.io.File;

import org.gradle.api.GradleException;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

public abstract class NativeRuntimeSource implements ValueSource<Boolean, NativeRuntimeSource.Params> {
    public interface Params extends ValueSourceParameters {
        Property<String> getCacheDir();
    }

    @Override
    public Boolean obtain() {
        try {
            NativeLoader.load(new File(getParameters().getCacheDir().get()));
        } catch (GradleException | LinkageError e) {
            return false;
        }
        return true;
    }
}
