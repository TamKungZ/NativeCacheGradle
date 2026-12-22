package dev.tamkungz.nativecache;

import org.gradle.api.GradleException;
import org.gradle.api.internal.GradleInternal;
import org.gradle.api.invocation.Gradle;
import org.gradle.internal.service.ServiceRegistry;

final class TransportHook {
    private static final String[] FACTORY_CLASSES = {
        "org.gradle.api.internal.artifacts.repositories.transport.RepositoryTransportFactory",
        "org.gradle.internal.resource.transport.RepositoryTransportFactory"
    };

    private TransportHook() {
    }

    static String proxySetting() {
        for (String property : new String[] {"http.proxyHost", "https.proxyHost"}) {
            String value = System.getProperty(property);
            if (value != null && !value.isEmpty()) {
                return property + "=" + value;
            }
        }
        return null;
    }

    static void install(Gradle gradle, NativeEngine engine) {
        String version = gradle.getGradleVersion();
        boolean active;
        try {
            Class<?> type = findFactoryClass(version);
            ServiceRegistry services = ((GradleInternal) gradle).getServices();
            active = ConnectorInstaller.wrapHttpFactories(services.get(type), engine);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new GradleException("native-cache: cannot hook into Gradle " + version + ": " + e
                    + ". This Gradle version is not supported. Set nativeCache { enabled = false } to leave this build to Gradle's own downloads.", e);
        }
        if (!active) {
            throw new GradleException("native-cache: Gradle " + version + " has no http connector to replace. "
                    + "Set nativeCache { enabled = false } to leave this build to Gradle's own downloads.");
        }
    }

    private static Class<?> findFactoryClass(String version) throws ClassNotFoundException {
        ClassLoader loader = TransportHook.class.getClassLoader();
        for (String name : FACTORY_CLASSES) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException notThisOne) {
                continue;
            }
        }
        throw new ClassNotFoundException("RepositoryTransportFactory is not where Gradle " + version + " keeps it");
    }
}
