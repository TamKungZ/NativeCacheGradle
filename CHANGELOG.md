# Changelog

All notable changes to this project are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and the project follows [Semantic Versioning](https://semver.org/).

## [0.1.0] - 2026-12-25

First release.

```kotlin
// settings.gradle.kts
plugins {
    id("me.tamkungz.nativecache") version "0.1.0"
}
```

### Added

#### Dependency cache

- Replaces Gradle's HTTP and HTTPS downloads for Maven and Ivy repositories with a Rust engine and a
  content-addressed store (`~/.native-cache` by default), shared between builds.
- Release artifacts are kept as they are. Snapshots, `maven-metadata.xml`, listings and unknown file types
  are trusted for `mutableTtlHours`, then revalidated with a conditional request.
- `--refresh-dependencies` revalidates through the native cache, and missing files are remembered for
  `missingTtlMinutes`.
- Basic and header authentication, with credentials sent only to the repository's own origin.
- JVM proxy settings and the JVM trust store are honoured.
- Offline mode through `offline` or `-Dnativecache.offline=true`.

#### Build cache

- Task outputs are stored in the same native store when the build cache is enabled. A configured remote
  cache, or a moved or disabled local cache, is left as it is.

#### Using the plugin

- Apply it in settings, in a project, or from an init script.
- Supports the configuration cache.
- Tasks `nativeFetch` (download listed artifacts, with optional SHA-256) and `nativeCacheStatus`.
- Pruning once a day by age (`retentionDays`) and size (`maxSizeMb`).
- Turn it off with `enabled = false` or `-Dnativecache.disable=true`.

#### Command line tool

- `native-cache stats`, `prune` and `clear-gradle`, attached to each GitHub release.

### Supported

- Gradle 7.6, 8.x and 9.x.
- x86_64 and ARM64 on Linux (glibc 2.17 or newer, and musl such as Alpine), Windows and macOS.

### Known limitations

- There is no fallback: when the native cache cannot serve a request, the build fails and says why.
- Gradle still keeps its own working copy of resolved files under `caches/modules-2`.
- Uploads to HTTP repositories are left to Gradle.
- With Gradle's own `--offline`, Gradle does not use the native cache. Use the plugin's `offline` option.
- On Gradle 7.6, an init script does not reach `buildSrc`, and Kotlin settings scripts need
  `configure<me.tamkungz.nativecache.NativeCacheExtension>` instead of `nativeCache { }`.

[0.1.0]: https://github.com/TamKungZ/NativeCacheGradle/releases/tag/v0.1.0
