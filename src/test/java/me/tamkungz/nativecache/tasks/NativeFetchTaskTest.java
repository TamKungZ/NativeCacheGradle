package me.tamkungz.nativecache.tasks;

import static me.tamkungz.nativecache.support.FixtureRepository.BODY;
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

class NativeFetchTaskTest extends FunctionalTestSupport {
    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void nativeFetchDownloadsOnceThenServesFromCache(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeFetchBuild("'http://127.0.0.1:" + server.getAddress().getPort() + "/a.jar'");

            BuildResult first = runner(installation, "fetch-1").withArguments("nativeFetch", "--configuration-cache", "--stacktrace").build();
            assertTrue(first.getOutput().contains("0 hits, 1 downloads, " + BODY.length() + " bytes"), first.getOutput());

            BuildResult second = runner(installation, "fetch-1").withArguments("nativeFetch", "--configuration-cache", "--stacktrace").build();
            assertTrue(second.getOutput().contains("1 hits, 0 downloads, 0 bytes"), second.getOutput());
            assertEquals(1, served.get("/a.jar").get());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void nativeFetchFailsOnHashMismatch(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            String wrong = new String(new char[64]).replace('\0', '0');
            writeFetchBuild("'http://127.0.0.1:" + server.getAddress().getPort() + "/a.jar#" + wrong + "'");

            BuildResult result = runner(installation, "mismatch").withArguments("nativeFetch", "--stacktrace").buildAndFail();
            assertTrue(result.getOutput().contains("sha256 mismatch"), result.getOutput());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aMistypedHashIsNotSilentlyIgnored(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeFetchBuild("'http://127.0.0.1:" + server.getAddress().getPort() + "/a.jar#abc123'");

            BuildResult result = runner(installation, "typo").withArguments("nativeFetch", "--stacktrace").buildAndFail();
            assertTrue(result.getOutput().contains("64 character sha256"), result.getOutput());
            assertTrue(served.isEmpty(), "nothing should have been downloaded: " + served);
        } finally {
            server.stop(0);
        }
    }
}
