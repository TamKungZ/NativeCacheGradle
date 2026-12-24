package me.tamkungz.nativecache.repository;

import static me.tamkungz.nativecache.support.FixtureRepository.start;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import me.tamkungz.nativecache.support.FunctionalTestSupport;
import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RepositoryAccessTest extends FunctionalTestSupport {
    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aServerErrorFailsTheBuildAndSaysWhy(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:forbidden:1.0", "");

            BuildResult result = runner(installation, "err-a").withArguments("printClasspath", "--stacktrace").buildAndFail();
            assertTrue(result.getOutput().contains("native-cache:"), result.getOutput());
            assertTrue(result.getOutput().contains("403"), result.getOutput());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void downloadsGoThroughTheConfiguredProxy(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer proxy = start(served);
        try {
            writeResolveBuild(1, "demo:lib:1.0", "");
            String build = new String(Files.readAllBytes(projectDir.resolve("build.gradle")), StandardCharsets.UTF_8);
            write("build.gradle", build.replace("127.0.0.1:1/", "repo.invalid/"));

            BuildResult result = runner(installation, "proxy").withArguments("printClasspath",
                    "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=" + proxy.getAddress().getPort(), "--stacktrace").build();
            assertTrue(result.getOutput().contains("lib-1.0.jar"), result.getOutput());
        } finally {
            proxy.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aPlainCredentialsBlockIsSentAsBasicAuthentication(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:lib:1.0", "");
            String build = new String(Files.readAllBytes(projectDir.resolve("build.gradle")), StandardCharsets.UTF_8);
            write("build.gradle", build.replace("/repo'", "/private'\n"
                    + "        credentials {\n            username = 'user'\n            password = 'pw'\n        }"));

            BuildResult result = runner(installation, "auth").withArguments("printClasspath", "--stacktrace").build();
            assertTrue(result.getOutput().contains("lib-1.0.jar"), result.getOutput());
        } finally {
            server.stop(0);
        }
    }
}
