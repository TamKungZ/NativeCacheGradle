package me.tamkungz.nativecache.buildcache;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.nio.file.Files;
import me.tamkungz.nativecache.support.FunctionalTestSupport;
import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class BuildCacheTest extends FunctionalTestSupport {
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
    void aChosenLocalBuildCacheDirectoryIsLeftAlone(String name, File installation) throws Exception {
        write("settings.gradle", "plugins { id 'me.tamkungz.nativecache' }\nrootProject.name = 'sample'\n"
                + "nativeCache { cacheDir = 'nc' }\nbuildCache { local { directory = file('saved-by-ci') } }\n");
        write("build.gradle", "plugins { id 'java' }\n");
        write("src/main/java/A.java", "public class A {}\n");

        BuildResult result = runner(installation, "kept").withArguments("compileJava", "--build-cache", "--stacktrace").build();
        assertTrue(!result.getOutput().contains("native build cache"), result.getOutput());
        assertTrue(Files.isDirectory(projectDir.resolve("saved-by-ci")), "Gradle's cache was not used");
    }
}
