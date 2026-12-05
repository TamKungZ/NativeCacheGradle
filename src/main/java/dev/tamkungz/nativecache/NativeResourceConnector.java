package dev.tamkungz.nativecache;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.gradle.api.resources.ResourceException;
import org.gradle.internal.resource.ExternalResource;
import org.gradle.internal.resource.ExternalResourceName;
import org.gradle.internal.resource.ReadableContent;
import org.gradle.internal.resource.ResourceExceptions;
import org.gradle.internal.resource.metadata.ExternalResourceMetaData;
import org.gradle.internal.resource.transfer.ExternalResourceConnector;

final class NativeResourceConnector implements ExternalResourceConnector {
    private static final String[] IMMUTABLE_SUFFIXES = {
        ".jar", ".pom", ".module", ".aar", ".zip", ".war", ".klib", ".asc", ".md5", ".sha1", ".sha256", ".sha512"
    };

    private final ExternalResourceConnector delegate;
    private final NativeEngine engine;

    NativeResourceConnector(ExternalResourceConnector delegate, NativeEngine engine) {
        this.delegate = delegate;
        this.engine = engine;
    }

    static boolean isImmutable(URI uri) {
        String path = uri.getPath();
        if (path == null || uri.getQuery() != null) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("snapshot")) {
            return false;
        }
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (name.startsWith("maven-metadata")) {
            return false;
        }
        for (String suffix : IMMUTABLE_SUFFIXES) {
            if (name.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public <T> T withContent(ExternalResourceName location, boolean revalidate,
            ExternalResource.ContentAndMetadataAction<T> action) throws ResourceException {
        URI uri = location.getUri();
        if (revalidate || !isImmutable(uri)) {
            return delegate.withContent(location, revalidate, action);
        }

        NativeSession.Outcome outcome = engine.fetch(uri.toString());
        if (outcome == null || outcome.kind == NativeSession.Kind.FAILED) {
            return delegate.withContent(location, revalidate, action);
        }
        if (outcome.kind == NativeSession.Kind.MISSING) {
            return null;
        }

        InputStream stream;
        try {
            stream = new FileInputStream(outcome.path);
        } catch (IOException e) {
            return delegate.withContent(location, revalidate, action);
        }
        try (InputStream in = stream) {
            return action.execute(in, new NativeMetaData(uri, outcome));
        } catch (IOException e) {
            throw ResourceExceptions.getFailed(uri, e);
        }
    }

    @Override
    public ExternalResourceMetaData getMetaData(ExternalResourceName location, boolean revalidate) throws ResourceException {
        return delegate.getMetaData(location, revalidate);
    }

    @Override
    public List<String> list(ExternalResourceName parent) throws ResourceException {
        return delegate.list(parent);
    }

    @Override
    public void upload(ReadableContent resource, ExternalResourceName destination) throws IOException {
        delegate.upload(resource, destination);
    }
}
