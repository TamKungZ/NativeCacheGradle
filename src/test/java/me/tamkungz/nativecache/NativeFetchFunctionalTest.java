package me.tamkungz.nativecache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.util.Properties;
import java.io.InputStream;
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
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NativeFetchFunctionalTest {
    private static final String BODY = "hello jar";
    private static final String JAR = "/repo/demo/lib/1.0/lib-1.0.jar";
    private static final String POM = "/repo/demo/lib/1.0/lib-1.0.pom";
    private static final String MODULE = "/repo/demo/lib/1.0/lib-1.0.module";
    private static final Pattern STATS = Pattern.compile("native cache: (\\d+) served locally \\((\\d+) revalidated\\), (\\d+) downloaded");

    // Windows cannot delete the native library while a TestKit daemon still has it loaded.
    @TempDir(cleanup = CleanupMode.NEVER)
    Path projectDir;

    @TempDir(cleanup = CleanupMode.NEVER)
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
    void taskOutputsComeBackFromTheNativeStore(String name, File installation) throws Exception {
        write("settings.gradle", "plugins { id 'me.tamkungz.nativecache' }\nrootProject.name = 'sample'\n"
                + "nativeCache { cacheDir = 'nc' }\n");
        write("build.gradle", "plugins { id 'java' }\n");
        write("src/main/java/A.java", "public class A {}\n");
        String[] arguments = {"clean", "compileJava", "--build-cache", "--configuration-cache", "--stacktrace"};

        BuildResult first = runner(installation, "outputs").withArguments(arguments).build();
        assertTrue(first.getOutput().contains("0 task outputs restored, 1 stored"), first.getOutput());
        Files.deleteIfExists(projectDir.resolve("nc/last-prune"));
        BuildResult second = runner(installation, "outputs").withArguments(arguments).build();
        assertTrue(second.getOutput().contains(":compileJava FROM-CACHE"), second.getOutput());
        assertTrue(second.getOutput().contains("1 task outputs restored, 0 stored"), second.getOutput());
        assertTrue(Files.exists(projectDir.resolve("nc/last-prune")), "retention was not applied");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void anInitScriptCoversBuildSrcToo(String name, File installation) throws Exception {
        assumeFalse(name.startsWith("gradle-7."), "Gradle 7 does not run init scripts for buildSrc");
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            String repository = "repositories { maven { url = 'http://127.0.0.1:" + server.getAddress().getPort()
                    + "/repo'\n allowInsecureProtocol = true } }\n";
            write("settings.gradle", "rootProject.name = 'sample'\n");
            write("buildSrc/build.gradle", "plugins { id 'java' }\n" + repository
                    + "dependencies { implementation 'demo:lib:1.0' }\n");
            write("build.gradle", "");
            write("init.gradle", "initscript { dependencies { classpath files(" + pluginClasspath() + ") } }\n"
                    + "apply plugin: me.tamkungz.nativecache.NativeCachePlugin\n");

            BuildResult result = runner(installation, "init", false)
                    .withArguments("help", "--init-script", "init.gradle", "--configuration-cache",
                            "-Dnativecache.cacheDir=" + projectDir.resolve("nc"), "--stacktrace")
                    .build();
            assertTrue(result.getOutput().contains("2 downloaded"), result.getOutput());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void buildSrcCanApplyThePluginItself(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            String plugin = "plugins { id 'me.tamkungz.nativecache' }\nnativeCache { cacheDir = '"
                    + projectDir.resolve("nc").toString().replace("\\", "/") + "' }\n";
            write("settings.gradle", plugin + "rootProject.name = 'sample'\n");
            write("buildSrc/settings.gradle", plugin);
            write("buildSrc/build.gradle", "plugins { id 'java' }\nrepositories { maven { url = 'http://127.0.0.1:"
                    + server.getAddress().getPort() + "/repo'\n allowInsecureProtocol = true } }\n"
                    + "dependencies { implementation 'demo:lib:1.0' }\n");
            write("build.gradle", "");

            runner(installation, "nested").withArguments("help", "--stacktrace").build();
            assertTrue(Files.isDirectory(projectDir.resolve("nc/objects")), "nothing went through the native cache");
            assertTrue(objectCount(projectDir.resolve("nc/objects")) >= 2, "nothing was stored");
        } finally {
            server.stop(0);
        }
    }

    private static long objectCount(Path objects) throws IOException {
        try (Stream<Path> files = Files.walk(objects)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void aChosenLocalBuildCacheDirectoryIsLeftAlone(String name, File installation) throws Exception {
        write("settings.gradle", "plugins { id 'me.tamkungz.nativecache' }\nrootProject.name = 'sample'\n"
                + "nativeCache { cacheDir = 'nc' }\nbuildCache { local { directory = file('saved-by-ci') } }\n");
        write("build.gradle", "plugins { id 'java' }\n");
        write("src/main/java/A.java", "public class A {}\n");

        BuildResult result = runner(installation, "kept").withArguments("compileJava", "--build-cache", "--stacktrace").build();
        assertTrue(!result.getOutput().contains("native build cache"), result.getOutput());
        assertTrue(Files.isDirectory(projectDir.resolve("saved-by-ci")), "Gradle's cache was not used");
    }

    private String pluginClasspath() throws IOException {
        Properties metadata = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/plugin-under-test-metadata.properties")) {
            metadata.load(in);
        }
        return "'" + metadata.getProperty("implementation-classpath").replace("\\", "/")
                .replace(File.pathSeparator, "', '") + "'";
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void theRemovedHybridModeIsRejectedWithAnExplanation(String name, File installation) throws Exception {
        Map<String, AtomicInteger> served = new ConcurrentHashMap<>();
        HttpServer server = start(served);
        try {
            writeResolveBuild(server.getAddress().getPort(), "demo:lib:1.0", "mode = 'hybrid'");

            BuildResult result = runner(installation, "mode").withArguments("printClasspath", "--stacktrace").buildAndFail();
            assertTrue(result.getOutput().contains("single mode"), result.getOutput());
        } finally {
            server.stop(0);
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("gradleVersions")
    void applyingInKotlinSettingsRegistersTheTasks(String name, File installation) throws Exception {
        write("settings.gradle.kts", "plugins { id(\"me.tamkungz.nativecache\") }\n"
                + "rootProject.name = \"sample\"\n"
                + "configure<me.tamkungz.nativecache.NativeCacheExtension> { setCacheDir(\"relative-cache\") }\n");

        BuildResult result = runner(installation, "settings").withArguments("nativeCacheStatus", "nativeFetch", "--stacktrace").build();
        File expected = new File(projectDir.toFile().getCanonicalFile(), "relative-cache");
        assertTrue(result.getOutput().contains(expected.getPath() + ": 0 entries"), result.getOutput());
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

    private static int[] stats(BuildResult result) {
        Matcher matcher = STATS.matcher(result.getOutput());
        assertTrue(matcher.find(), result.getOutput());
        return new int[] {Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(3))};
    }

    private GradleRunner runner(File installation, String gradleHome) throws IOException {
        return runner(installation, gradleHome, true);
    }

    private GradleRunner runner(File installation, String gradleHome, boolean pluginClasspath) throws IOException {
        Path home = daemonHome(gradleHome);
        GradleRunner runner = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withTestKitDir(home.toFile());
        if (pluginClasspath) {
            runner.withPluginClasspath();
        }
        return installation == null ? runner : runner.withGradleInstallation(installation);
    }

    private Path daemonHome(String name) throws IOException {
        Path home = Files.createDirectories(gradleHomes.resolve(name));
        Files.write(home.resolve("gradle.properties"),
                "org.gradle.jvmargs=-Xmx384m\norg.gradle.daemon.idletimeout=5000\n".getBytes(StandardCharsets.UTF_8));
        return home;
    }

    private void writeFetchBuild(String artifact) throws IOException {
        write("settings.gradle", "rootProject.name = 'sample'\n");
        write("build.gradle", "plugins { id 'me.tamkungz.nativecache' }\n"
                + "nativeCache {\n"
                + "    cacheDir = file('cache')\n"
                + "    concurrency = 2\n"
                + "}\n"
                + "nativeFetch {\n"
                + "    artifacts.add(" + artifact + ")\n"
                + "}\n");
    }

    private void writeResolveBuild(int port, String dependency, String extraConfig) throws IOException {
        write("settings.gradle", "rootProject.name = 'sample'\n");
        write("build.gradle", "plugins {\n"
                + "    id 'java'\n"
                + "    id 'me.tamkungz.nativecache'\n"
                + "}\n"
                + "nativeCache {\n"
                + "    cacheDir = file('native-cache')\n"
                + "    " + extraConfig + "\n"
                + "}\n"
                + "repositories {\n"
                + "    maven {\n"
                + "        url = 'http://127.0.0.1:" + port + "/repo'\n"
                + "        allowInsecureProtocol = true\n"
                + "    }\n"
                + "}\n"
                + "dependencies {\n"
                + "    implementation '" + dependency + "'\n"
                + "}\n"
                + "tasks.register('printClasspath') {\n"
                + "    doLast {\n"
                + "        configurations.compileClasspath.files.each { println it.name }\n"
                + "    }\n"
                + "}\n");
    }

    private void write(String file, String content) throws IOException {
        Files.createDirectories(projectDir.resolve(file).getParent());
        Files.write(projectDir.resolve(file), content.getBytes(StandardCharsets.UTF_8));
    }

    private static HttpServer start(Map<String, AtomicInteger> served) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            served.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();
            if (path.startsWith("/private/")) {
                if (!"Basic dXNlcjpwdw==".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    exchange.close();
                    return;
                }
                path = "/repo/" + path.substring("/private/".length());
            }
            byte[] body;
            if (path.equals("/a.jar") || path.equals(JAR)) {
                body = BODY.getBytes(StandardCharsets.UTF_8);
            } else if (path.equals(POM)) {
                body = pom("lib").getBytes(StandardCharsets.UTF_8);
            } else if (path.equals("/repo/demo/forbidden/1.0/forbidden-1.0.pom")) {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return server;
    }

    private static String pom(String artifact) {
        return "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion>"
                + "<groupId>demo</groupId><artifactId>" + artifact + "</artifactId><version>1.0</version>"
                + "</project>";
    }
}
