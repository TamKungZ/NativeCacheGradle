package me.tamkungz.nativecache.engine;

import static me.tamkungz.nativecache.support.FixtureRepository.JAR;
import static me.tamkungz.nativecache.support.FixtureRepository.MODULE;
import static me.tamkungz.nativecache.support.FixtureRepository.POM;
import static me.tamkungz.nativecache.support.FixtureRepository.start;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import me.tamkungz.nativecache.support.FunctionalTestSupport;
import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class DependencyCacheTest extends FunctionalTestSupport {
    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aFreshGradleHomeIsServedFromTheNativeCache(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:lib:1.0", "");

            BuildResult first = runner(installation, "home-a").withArguments("printClasspath", "--stacktrace").build();
            assertTrue(first.getOutput().contains("lib-1.0.jar"), first.getOutput());
            assertEquals(0, stats(first)[0], first.getOutput());
            assertTrue(stats(first)[1] >= 1, first.getOutput());
            assertEquals(1, served.get(JAR).get());

            BuildResult second = runner(installation, "home-b").withArguments("printClasspath", "--stacktrace").build();
            assertTrue(second.getOutput().contains("lib-1.0.jar"), second.getOutput());
            assertTrue(stats(second)[0] >= 1, second.getOutput());
            assertEquals(0, stats(second)[1], second.getOutput());
            assertEquals(1, served.get(JAR).get());
            assertEquals(1, served.get(POM).get());
            AtomicInteger moduleRequests = served.get(MODULE);
            assertTrue(moduleRequests == null || moduleRequests.get() == 1, "the 404 for the module file was asked again: " + moduleRequests);

            BuildResult status = runner(installation, "home-b").withArguments("nativeCacheStatus", "--stacktrace").build();
            assertTrue(status.getOutput().contains("native cache"), status.getOutput());
            assertTrue(status.getOutput().contains("gradle cache"), status.getOutput());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void offlineUsesOnlyTheNativeCache(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:lib:1.0", "");
            runner(installation, "off-a").withArguments("printClasspath", "--stacktrace").build();
            int jarRequests = served.get(JAR).get();

            BuildResult offline = runner(installation, "off-b").withArguments("printClasspath", "-Dnativecache.offline=true", "--stacktrace").build();
            assertTrue(offline.getOutput().contains("lib-1.0.jar"), offline.getOutput());
            assertEquals(jarRequests, served.get(JAR).get());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aBrokenNativeLibraryIsReportedNotSkipped(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:lib:1.0", "");

            BuildResult result = runner(installation, "broken").withArguments("printClasspath", "-Dnativecache.lib=" + projectDir.resolve("missing.so"), "--stacktrace").buildAndFail();
            assertTrue(result.getOutput().contains("native-cache: cannot start the native engine"), result.getOutput());
            assertTrue(served.isEmpty(), "Gradle must not have downloaded anything itself: " + served);
        } finally {
            server.stop(0);
        }
    }
}
