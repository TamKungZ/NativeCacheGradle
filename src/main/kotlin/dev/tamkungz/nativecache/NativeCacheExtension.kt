package dev.tamkungz.nativecache

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property

abstract class NativeCacheExtension {
    abstract val cacheDir: DirectoryProperty
    abstract val concurrency: Property<Int>
}
