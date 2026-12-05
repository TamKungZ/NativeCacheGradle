package dev.tamkungz.nativecache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NativeFetchFunctionalTest {
    private static final String BODY = "hello jar";
    private static final Pattern STATS = Pattern.compile("native cache: (\\d+) served locally, (\\d+) downloaded");

    @TempDir
    Path projectDir;

    @TempDir
    Path gradleHomes;

    static Stream<Arguments> gradleVersions() {
        List<Arguments> result = new ArrayList<>();
        for (String entry : System.getProperty("gradle.installations", "").split(File.pathSeparator)) {
            if (!entry.isEmpty()) {
                File installation = new File(entry);
                result.add(Arguments.of(installation.getName(), installation));
            }
        }
        if (result.isEmpty()) {
            result.add(Arguments.of("current", null));
        }
        return result.stream();
    }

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

    private static int[] stats(BuildResult result) {
        Matcher matcher = STATS.matcher(result.getOutput());
        assertTrue(matcher.find(), result.getOutput());
        return new int[] {Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))};
    }

    private GradleRunner runner(File installation, String gradleHome) throws IOException {
        Path home = Files.createDirectories(gradleHomes.resolve(gradleHome));
        GradleRunner runner = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withTestKitDir(home.toFile())
                .withPluginClasspath();
        return installation == null ? runner : runner.withGradleInstallation(installation);
    }

    private void writeFetchBuild(String artifact) throws IOException {
        write("settings.gradle", "rootProject.name = 'sample'\n");
        write("build.gradle", "plugins { id 'dev.tamkungz.nativecache' }\n"
                + "nativeCache {\n"
                + "    cacheDir = file('cache')\n"
                + "    concurrency = 2\n"
                + "}\n"
                + "nativeFetch {\n"
                + "    artifacts.add(" + artifact + ")\n"
                + "}\n");
    }

    private void write(String file, String content) throws IOException {
        Files.write(projectDir.resolve(file), content.getBytes(StandardCharsets.UTF_8));
    }
}
