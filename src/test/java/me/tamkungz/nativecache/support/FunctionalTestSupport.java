package me.tamkungz.nativecache.support;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.provider.Arguments;

public abstract class FunctionalTestSupport {
    private static final Pattern STATS = Pattern.compile("native cache: (\\d+) served locally \\((\\d+) revalidated\\), (\\d+) downloaded");

    @TempDir(cleanup = CleanupMode.NEVER)
    protected Path projectDir;

    @TempDir(cleanup = CleanupMode.NEVER)
    protected Path gradleHomes;

    protected static Stream<Arguments> gradleVersions() {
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

    protected GradleRunner runner(File installation, String gradleHome) throws IOException {
        return runner(installation, gradleHome, true);
    }

    protected GradleRunner runner(File installation, String gradleHome, boolean pluginClasspath) throws IOException {
        Path home = daemonHome(gradleHome);
        GradleRunner runner = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withTestKitDir(home.toFile());
        if (pluginClasspath) {
            runner.withPluginClasspath();
        }
        return installation == null ? runner : runner.withGradleInstallation(installation);
    }

    protected Path daemonHome(String name) throws IOException {
        Path home = Files.createDirectories(gradleHomes.resolve(name));
        Files.write(home.resolve("gradle.properties"),
                "org.gradle.jvmargs=-Xmx384m\norg.gradle.daemon.idletimeout=5000\n".getBytes(StandardCharsets.UTF_8));
        return home;
    }

    protected void write(String file, String content) throws IOException {
        Files.createDirectories(projectDir.resolve(file).getParent());
        Files.write(projectDir.resolve(file), content.getBytes(StandardCharsets.UTF_8));
    }

    protected void writeFetchBuild(String artifact) throws IOException {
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

    protected void writeResolveBuild(int port, String dependency, String extraConfig) throws IOException {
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

    protected static int[] stats(BuildResult result) {
        Matcher matcher = STATS.matcher(result.getOutput());
        assertTrue(matcher.find(), result.getOutput());
        return new int[] {Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(3))};
    }

    protected String pluginClasspath() throws IOException {
        Properties metadata = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/plugin-under-test-metadata.properties")) {
            metadata.load(in);
        }
        return "'" + metadata.getProperty("implementation-classpath").replace("\\", "/")
                .replace(File.pathSeparator, "', '") + "'";
    }
}
