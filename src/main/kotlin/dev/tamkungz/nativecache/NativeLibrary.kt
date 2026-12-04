package dev.tamkungz.nativecache

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

interface NativeCacheLibrary : Library {
    fun nc_open(root: String, concurrency: Int): Pointer?
    fun nc_close(handle: Pointer)
    fun nc_fetch_many(handle: Pointer, requests: String): Pointer?
    fun nc_stats(handle: Pointer): Pointer?
    fun nc_free_string(value: Pointer)
}

object NativeLoader {
    private const val OVERRIDE_PROPERTY = "nativecache.lib"

    fun load(cacheRoot: File): NativeCacheLibrary {
        val path = System.getProperty(OVERRIDE_PROPERTY) ?: extract(cacheRoot).absolutePath
        return Native.load(path, NativeCacheLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    }

    private fun extract(cacheRoot: File): File {
        val resource = "/native/${platform()}/${libraryFileName()}"
        val bytes = NativeLoader::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: throw GradleException(
                "No bundled native library for ${platform()}. Build the plugin on this platform or set -D$OVERRIDE_PROPERTY=<path>."
            )
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
        val target = File(cacheRoot, "lib/$digest/${libraryFileName()}")
        if (!target.isFile) {
            target.parentFile.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${ProcessHandle.current().pid()}.tmp")
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    private fun platform(): String {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val osId = when {
            "win" in os -> "windows"
            "mac" in os || "darwin" in os -> "macos"
            else -> "linux"
        }
        val archId = if (arch == "aarch64" || arch == "arm64") "aarch64" else "x86_64"
        return "$osId-$archId"
    }

    private fun libraryFileName(): String {
        val os = System.getProperty("os.name").lowercase()
        return when {
            "win" in os -> "native_cache.dll"
            "mac" in os || "darwin" in os -> "libnative_cache.dylib"
            else -> "libnative_cache.so"
        }
    }
}

class NativeSession(private val library: NativeCacheLibrary, root: File, concurrency: Int) : AutoCloseable {
    private val handle: Pointer = library.nc_open(root.absolutePath, concurrency)
        ?: throw GradleException("Could not open native cache at $root")

    fun fetchMany(requests: List<Pair<String, String?>>): List<Result<String>> {
        val payload = requests.joinToString("\n") { (url, sha) -> if (sha == null) url else "$url\t$sha" }
        val response = takeString(library.nc_fetch_many(handle, payload))
            ?: throw GradleException("Native fetch failed")
        return response.split("\n").map { line ->
            val kind = line.substringBefore('\t')
            val value = line.substringAfter('\t', "")
            if (kind == "ok") Result.success(value) else Result.failure(GradleException(value))
        }
    }

    fun stats(): Stats {
        val parts = takeString(library.nc_stats(handle))?.split("\t").orEmpty()
        return Stats(parts.getOrNull(0)?.toLongOrNull() ?: 0, parts.getOrNull(1)?.toLongOrNull() ?: 0, parts.getOrNull(2)?.toLongOrNull() ?: 0)
    }

    override fun close() = library.nc_close(handle)

    private fun takeString(pointer: Pointer?): String? {
        if (pointer == null) return null
        return try {
            pointer.getString(0, "UTF-8")
        } finally {
            library.nc_free_string(pointer)
        }
    }

    data class Stats(val hits: Long, val misses: Long, val bytes: Long)
}
