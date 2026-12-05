package dev.tamkungz.nativecache;

import org.gradle.api.internal.GradleInternal;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.internal.service.ServiceRegistry;

final class TransportHook {
    private static final Logger LOGGER = Logging.getLogger(TransportHook.class);
    private static final String[] FACTORY_CLASSES = {
        "org.gradle.api.internal.artifacts.repositories.transport.RepositoryTransportFactory",
        "org.gradle.internal.resource.transport.RepositoryTransportFactory"
    };

    private TransportHook() {
    }

    static boolean proxyConfigured() {
        for (String property : new String[] {"http.proxyHost", "https.proxyHost"}) {
            String value = System.getProperty(property);
            if (value != null && !value.isEmpty()) {
                return true;
            }
        }
        for (String variable : new String[] {"HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"}) {
            String value = System.getenv(variable);
            if (value != null && !value.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean install(Gradle gradle, NativeEngine engine) {
        try {
            Class<?> type = findFactoryClass(gradle);
            ServiceRegistry services = ((GradleInternal) gradle).getServices();
            boolean active = ConnectorInstaller.wrapHttpFactories(services.get(type), engine);
            if (!active) {
                LOGGER.warn("native cache: no http connector found, integration not installed");
            }
            return active;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("native cache: integration unavailable on this Gradle version: {}", e.toString());
            return false;
        }
    }

    private static Class<?> findFactoryClass(Gradle gradle) throws ClassNotFoundException {
        ClassLoader loader = GradleInternal.class.getClassLoader();
        for (String name : FACTORY_CLASSES) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException ignored) {
                continue;
            }
        }
        throw new ClassNotFoundException("RepositoryTransportFactory not found in Gradle " + gradle.getGradleVersion());
    }
}
