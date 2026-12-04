import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-gradle-plugin`
    kotlin("jvm") version "2.0.21"
}

group = "dev.tamkungz"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation("net.java.dev.jna:jna:5.14.0")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

gradlePlugin {
    plugins {
        create("nativeCache") {
            id = "dev.tamkungz.nativecache"
            implementationClass = "dev.tamkungz.nativecache.NativeCachePlugin"
        }
    }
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

sourceSets.main {
    resources.srcDir(bundledDir)
}

tasks.processResources {
    dependsOn(bundleNative)
}
