plugins {
    `java-gradle-plugin`
    `maven-publish`
}

group = "me.tamkungz"
version = "0.1.0"
description = "Gradle plugin with a native Rust cache for dependency downloads and build outputs"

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
            id = "me.tamkungz.nativecache"
            implementationClass = "me.tamkungz.nativecache.NativeCachePlugin"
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

val owner = "TamKungZ_"
val ownerEmail = "dev@tamkungz.me"
val licenseId = "Apache-2.0"
val licenseName = "Apache License, Version 2.0"
val licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0.txt"
val repositoryUrl = "https://github.com/TamKungZ/NativeCacheGradle"

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set(project.name)
            description.set(project.description)
            url.set(repositoryUrl)
            inceptionYear.set("2026")
            scm {
                url.set(repositoryUrl)
                connection.set("scm:git:$repositoryUrl.git")
                developerConnection.set("scm:git:$repositoryUrl.git")
            }
            licenses {
                license {
                    name.set(licenseName)
                    url.set(licenseUrl)
                    distribution.set("repo")
                }
            }
            developers {
                developer {
                    id.set(owner)
                    name.set(owner)
                    email.set(ownerEmail)
                }
            }
        }
    }
}

val nativePlatforms = prebuiltNatives
    ?.let { directory -> file(directory).listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() }
    ?.joinToString(",")
    ?: "$platformOs-$platformArch"

val revision = if (file(".git").exists()) {
    providers.exec {
        commandLine("git", "rev-parse", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
} else {
    ""
}

tasks.withType<Jar>().configureEach {
    from(files("LICENSE", "NOTICE")) {
        into("META-INF")
    }
    manifest {
        attributes(
            "Specification-Title" to project.name,
            "Specification-Version" to project.version,
            "Specification-Vendor" to owner,
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to owner,
            "Implementation-URL" to repositoryUrl,
            "Automatic-Module-Name" to "me.tamkungz.nativecache",
            "Bundle-License" to "$licenseId;link=\"$licenseUrl\"",
            "Developer" to "$owner <$ownerEmail>",
            "Created-By" to "Gradle ${gradle.gradleVersion}",
            "Build-Jdk-Spec" to System.getProperty("java.specification.version"),
            "Native-Platforms" to nativePlatforms
        )
        if (revision.isNotEmpty()) {
            attributes("Implementation-Build-Revision" to revision)
        }
    }
}
