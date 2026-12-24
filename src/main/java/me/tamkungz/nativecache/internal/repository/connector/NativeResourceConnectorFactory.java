package me.tamkungz.nativecache.internal.repository.connector;

import java.util.Set;

import me.tamkungz.nativecache.internal.engine.NativeEngine;
import me.tamkungz.nativecache.internal.repository.auth.AuthHeaders;
import org.gradle.authentication.Authentication;
import org.gradle.internal.resource.connector.ResourceConnectorFactory;
import org.gradle.internal.resource.connector.ResourceConnectorSpecification;
import org.gradle.internal.resource.transfer.ExternalResourceConnector;

public final class NativeResourceConnectorFactory implements ResourceConnectorFactory {
    private final ResourceConnectorFactory delegate;
    private final NativeEngine engine;

    public NativeResourceConnectorFactory(ResourceConnectorFactory delegate, NativeEngine engine) {
        this.delegate = delegate;
        this.engine = engine;
    }

    @Override
    public Set<String> getSupportedProtocols() {
        return delegate.getSupportedProtocols();
    }

    @Override
    public Set<Class<? extends Authentication>> getSupportedAuthentication() {
        return delegate.getSupportedAuthentication();
    }

    @Override
    public ExternalResourceConnector createResourceConnector(ResourceConnectorSpecification connectionDetails) {
        String[] auth = AuthHeaders.from(connectionDetails);
        return new NativeResourceConnector(delegate.createResourceConnector(connectionDetails), engine, auth);
    }
}
