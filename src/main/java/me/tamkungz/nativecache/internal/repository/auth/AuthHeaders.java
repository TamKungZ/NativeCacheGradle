package me.tamkungz.nativecache.internal.repository.auth;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;

import org.gradle.api.GradleException;
import org.gradle.api.credentials.Credentials;
import org.gradle.api.credentials.HttpHeaderCredentials;
import org.gradle.api.credentials.PasswordCredentials;
import org.gradle.authentication.Authentication;
import org.gradle.authentication.http.BasicAuthentication;
import org.gradle.authentication.http.HttpHeaderAuthentication;
import org.gradle.internal.resource.connector.ResourceConnectorSpecification;

public final class AuthHeaders {
    private static final String ESCAPE_HATCH = " Set nativeCache { enabled = false } to leave this build to Gradle's own downloads.";

    private AuthHeaders() {
    }

    public static String[] from(ResourceConnectorSpecification spec) {
        Collection<Authentication> authentications = spec.getAuthentications();
        if (authentications.isEmpty()) {
            return null;
        }
        if (authentications.size() != 1) {
            throw unsupported("a repository declares " + authentications.size() + " authentication schemes and native-cache supports exactly one");
        }
        Authentication authentication = authentications.iterator().next();
        Credentials credentials;
        try {
            credentials = spec.getCredentials(Credentials.class);
        } catch (RuntimeException e) {
            throw unsupported("the credentials of a repository could not be read (" + e + ")");
        }

        boolean implicit = "org.gradle.internal.authentication.AllSchemesAuthentication".equals(authentication.getClass().getName());
        if (implicit && !(credentials instanceof PasswordCredentials)) {
            throw unsupported("a repository declares credentials other than a username and password without an authentication scheme, "
                    + "add authentication { create<HttpHeaderAuthentication>(\"header\") }");
        }
        if (implicit || authentication instanceof BasicAuthentication) {
            if (!(credentials instanceof PasswordCredentials)) {
                throw unsupported("a repository uses basic authentication without a username and password");
            }
            PasswordCredentials password = (PasswordCredentials) credentials;
            if (password.getUsername() == null || password.getPassword() == null) {
                throw unsupported("a repository uses basic authentication but its username or password is not set");
            }
            String token = password.getUsername() + ":" + password.getPassword();
            return checked("Authorization", "Basic " + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8)));
        }
        if (authentication instanceof HttpHeaderAuthentication) {
            if (!(credentials instanceof HttpHeaderCredentials)) {
                throw unsupported("a repository uses header authentication without header credentials");
            }
            HttpHeaderCredentials header = (HttpHeaderCredentials) credentials;
            if (header.getName() == null || header.getValue() == null) {
                throw unsupported("a repository uses header authentication but the header name or value is not set");
            }
            return checked(header.getName(), header.getValue());
        }
        throw unsupported("a repository uses " + describe(authentication) + " authentication, and only basic and header authentication are supported");
    }

    private static String describe(Authentication authentication) {
        for (Class<?> type : authentication.getClass().getInterfaces()) {
            if (type.getName().startsWith("org.gradle.authentication")) {
                return type.getSimpleName();
            }
        }
        return authentication.getClass().getSimpleName();
    }

    private static String[] checked(String name, String value) {
        for (char c : (name + value).toCharArray()) {
            if (c == '\n' || c == '\r' || c == '\t') {
                throw unsupported("a repository credential contains a tab or line break");
            }
        }
        return new String[] {name, value};
    }

    private static GradleException unsupported(String reason) {
        return new GradleException("native-cache: " + reason + "." + ESCAPE_HATCH);
    }
}
