package me.tamkungz.nativecache.setup;

import static me.tamkungz.nativecache.support.FixtureRepository.start;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import me.tamkungz.nativecache.support.FunctionalTestSupport;
import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PluginApplicationTest extends FunctionalTestSupport {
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

    private static long objectCount(Path objects) throws IOException {
        try (Stream<Path> files = Files.walk(objects)) {
            return files.filter(Files::isRegularFile).count();
        }
    }
}
