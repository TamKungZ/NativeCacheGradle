package me.tamkungz.nativecache.internal.repository.connector;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.Locale;

import me.tamkungz.nativecache.internal.engine.NativeEngine;
import me.tamkungz.nativecache.internal.session.FetchOutcome;
import org.gradle.api.resources.ResourceException;
import org.gradle.internal.resource.ExternalResource;
import org.gradle.internal.resource.ExternalResourceName;
import org.gradle.internal.resource.ReadableContent;
import org.gradle.internal.resource.ResourceExceptions;
import org.gradle.internal.resource.metadata.ExternalResourceMetaData;
import org.gradle.internal.resource.transfer.ExternalResourceConnector;
import org.gradle.internal.resource.transport.http.ApacheDirectoryListingParser;

final class NativeResourceConnector implements ExternalResourceConnector {
    private final ExternalResourceConnector uploader;
    private final NativeEngine engine;
    private final String[] auth;

    NativeResourceConnector(ExternalResourceConnector uploader, NativeEngine engine, String[] auth) {
        this.uploader = uploader;
        this.engine = engine;
        this.auth = auth;
    }

    static String describe(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        String hint = "";
        if (lower.contains("certificate") || lower.contains("unknownissuer") || lower.contains("tls")) {
            hint = " (the native engine trusts the certificates of the JVM that runs Gradle, see javax.net.ssl.trustStore)";
        }
        return "native-cache: " + message + hint;
    }

    private static ResourceException failure(URI uri, String message) {
        return ResourceExceptions.getFailed(uri, new IOException(describe(message)));
    }

    private static URI requireHttp(URI uri) {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw failure(uri, "unsupported URL scheme '" + scheme + "', only http and https repositories are handled");
        }
        return uri;
    }

    private static InputStream open(URI uri, FetchOutcome outcome) {
        try {
            return new FileInputStream(outcome.path);
        } catch (IOException e) {
            throw failure(uri, "cannot read the cached file " + outcome.path + ": " + e.getMessage());
        }
    }

    @Override
    public <T> T withContent(ExternalResourceName location, boolean revalidate,
            ExternalResource.ContentAndMetadataAction<T> action) throws ResourceException {
        URI uri = requireHttp(location.getUri());
        FetchOutcome outcome = engine.fetch(engine.policy().request(uri, revalidate, false, auth));
        if (outcome.kind == FetchOutcome.Kind.FAILED) {
            throw failure(uri, outcome.message);
        }
        if (outcome.kind == FetchOutcome.Kind.MISSING) {
            return null;
        }
        InputStream stream = open(uri, outcome);
        try (InputStream in = stream) {
            return action.execute(in, new NativeMetaData(uri, outcome));
        } catch (IOException e) {
            throw ResourceExceptions.getFailed(uri, e);
        }
    }

    @Override
    public ExternalResourceMetaData getMetaData(ExternalResourceName location, boolean revalidate) throws ResourceException {
        URI uri = requireHttp(location.getUri());
        FetchOutcome outcome = engine.fetch(engine.policy().request(uri, revalidate, true, auth));
        if (outcome.kind == FetchOutcome.Kind.FAILED) {
            throw failure(uri, outcome.message);
        }
        if (outcome.kind == FetchOutcome.Kind.MISSING) {
            return null;
        }
        return new NativeMetaData(uri, outcome);
    }

    @Override
    public List<String> list(ExternalResourceName parent) throws ResourceException {
        URI uri = requireHttp(parent.getUri());
        FetchOutcome outcome = engine.fetch(engine.policy().request(uri, true, false, auth));
        if (outcome.kind == FetchOutcome.Kind.FAILED) {
            throw failure(uri, outcome.message);
        }
        if (outcome.kind == FetchOutcome.Kind.MISSING) {
            return null;
        }
        InputStream stream = open(uri, outcome);
        try (InputStream in = stream) {
            return new ApacheDirectoryListingParser().parse(uri, in, outcome.contentType.isEmpty() ? null : outcome.contentType);
        } catch (Exception e) {
            throw new ResourceException(uri, String.format("Unable to parse HTTP directory listing for '%s'.", uri), e);
        }
    }

    @Override
    public void upload(ReadableContent resource, ExternalResourceName destination) throws IOException {
        uploader.upload(resource, destination);
    }
}
