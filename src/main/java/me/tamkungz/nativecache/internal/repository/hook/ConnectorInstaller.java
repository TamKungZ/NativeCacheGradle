package me.tamkungz.nativecache.internal.repository.hook;

import java.lang.reflect.Field;
import java.util.List;
import java.util.ListIterator;
import java.util.Set;

import me.tamkungz.nativecache.internal.engine.NativeEngine;
import me.tamkungz.nativecache.internal.repository.connector.NativeResourceConnectorFactory;
import org.gradle.internal.resource.connector.ResourceConnectorFactory;

final class ConnectorInstaller {
    static final String FIELD = "registeredProtocols";

    private ConnectorInstaller() {
    }

    @SuppressWarnings("unchecked")
    static boolean wrapHttpFactories(Object transportFactory, NativeEngine engine) throws ReflectiveOperationException {
        Field field = transportFactory.getClass().getDeclaredField(FIELD);
        field.setAccessible(true);
        List<ResourceConnectorFactory> factories = (List<ResourceConnectorFactory>) field.get(transportFactory);

        boolean active = false;
        ListIterator<ResourceConnectorFactory> iterator = factories.listIterator();
        while (iterator.hasNext()) {
            ResourceConnectorFactory factory = iterator.next();
            if (factory instanceof NativeResourceConnectorFactory) {
                active = true;
            } else if (supportsHttp(factory)) {
                iterator.set(new NativeResourceConnectorFactory(factory, engine));
                active = true;
            }
        }
        return active;
    }

    private static boolean supportsHttp(ResourceConnectorFactory factory) {
        Set<String> protocols = factory.getSupportedProtocols();
        return protocols.contains("https") || protocols.contains("http");
    }
}
