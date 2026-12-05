package dev.tamkungz.nativecache;

import java.util.Set;
import org.gradle.authentication.Authentication;
import org.gradle.internal.resource.connector.ResourceConnectorFactory;
import org.gradle.internal.resource.connector.ResourceConnectorSpecification;
import org.gradle.internal.resource.transfer.ExternalResourceConnector;

final class NativeResourceConnectorFactory implements ResourceConnectorFactory {
    private final ResourceConnectorFactory delegate;
    private final NativeEngine engine;

    NativeResourceConnectorFactory(ResourceConnectorFactory delegate, NativeEngine engine) {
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
        ExternalResourceConnector original = delegate.createResourceConnector(connectionDetails);
        if (!connectionDetails.getAuthentications().isEmpty()) {
            return original;
        }
        return new NativeResourceConnector(original, engine);
    }
}
