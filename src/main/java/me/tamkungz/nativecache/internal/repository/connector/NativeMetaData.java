package me.tamkungz.nativecache.internal.repository.connector;

import java.net.URI;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Date;

import me.tamkungz.nativecache.internal.session.FetchOutcome;
import org.gradle.internal.hash.HashCode;
import org.gradle.internal.resource.metadata.ExternalResourceMetaData;

final class NativeMetaData implements ExternalResourceMetaData {
    private final URI location;
    private final FetchOutcome outcome;

    NativeMetaData(URI location, FetchOutcome outcome) {
        this.location = location;
        this.outcome = outcome;
    }

    @Override
    public URI getLocation() {
        return location;
    }

    @Override
    public Date getLastModified() {
        if (outcome.lastModified.isEmpty()) {
            return null;
        }
        try {
            return Date.from(ZonedDateTime.parse(outcome.lastModified, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    public String getContentType() {
        return outcome.contentType.isEmpty() ? null : outcome.contentType;
    }

    @Override
    public String getFilename() {
        String path = location.getPath();
        if (path == null) {
            return null;
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public long getContentLength() {
        return outcome.size;
    }

    @Override
    public String getEtag() {
        return outcome.etag.isEmpty() ? null : outcome.etag;
    }

    @Override
    public HashCode getSha1() {
        return null;
    }

    public boolean wasMissing() {
        return false;
    }
}
