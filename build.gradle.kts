plugins {
    `java-gradle-plugin`
    `maven-publish`
}

group = "dev.tamkungz"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation("net.java.dev.jna:jna:5.14.0")

    testImplementation(platform("org.junit:junit-bom:5.11.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
}

gradlePlugin {
    plugins {
        create("nativeCache") {
            id = "dev.tamkungz.nativecache"
            implementationClass = "dev.tamkungz.nativecache.NativeCachePlugin"
        }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("gradle.installations", providers.gradleProperty("gradleInstallations").getOrElse(""))
}

val osName = System.getProperty("os.name").lowercase()
val osArch = System.getProperty("os.arch").lowercase()
val platformOs = when {
    "win" in osName -> "windows"
    "mac" in osName || "darwin" in osName -> "macos"
    else -> "linux"
}
val platformArch = if (osArch == "aarch64" || osArch == "arm64") "aarch64" else "x86_64"
val libraryFile = when (platformOs) {
    "windows" -> "native_cache.dll"
    "macos" -> "libnative_cache.dylib"
    else -> "libnative_cache.so"
}

val nativeDir = layout.projectDirectory.dir("native")
val bundledDir = layout.buildDirectory.dir("generated/native")

val buildNative by tasks.registering(Exec::class) {
    workingDir = nativeDir.asFile
    commandLine("cargo", "build", "--release")
    inputs.dir(nativeDir.dir("src"))
    inputs.file(nativeDir.file("Cargo.toml"))
    inputs.file(nativeDir.file("Cargo.lock"))
    outputs.file(nativeDir.file("target/release/$libraryFile"))
}

val bundleNative by tasks.registering(Copy::class) {
    dependsOn(buildNative)
    from(nativeDir.file("target/release/$libraryFile"))
    into(bundledDir.map { it.dir("native/$platformOs-$platformArch") })
}

val prebuiltNatives = providers.gradleProperty("prebuiltNatives").orNull

if (prebuiltNatives == null) {
    sourceSets.main {
        resources.srcDir(bundledDir)
    }
    tasks.processResources {
        dependsOn(bundleNative)
    }
} else {
    tasks.processResources {
        from(prebuiltNatives) {
            into("native")
        }
    }
}
