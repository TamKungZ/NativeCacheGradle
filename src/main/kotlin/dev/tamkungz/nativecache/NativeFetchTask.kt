package dev.tamkungz.nativecache

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction

abstract class NativeFetchTask : DefaultTask() {
    @get:Input
    abstract val artifacts: ListProperty<String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:Internal
    abstract val concurrency: Property<Int>

    @TaskAction
    fun fetch() {
        val requests = artifacts.get().map(::parse)
        if (requests.isEmpty()) return

        val root = cacheDir.get().asFile
        val library = NativeLoader.load(root)
        NativeSession(library, root, concurrency.get()).use { session ->
            val results = session.fetchMany(requests)
            val failures = requests.zip(results).filter { it.second.isFailure }
            requests.zip(results).filter { it.second.isSuccess }.forEach { (request, result) ->
                logger.info("{} -> {}", request.first, result.getOrThrow())
            }
            val stats = session.stats()
            logger.lifecycle("native cache: ${stats.hits} hits, ${stats.misses} downloads, ${stats.bytes} bytes")
            if (failures.isNotEmpty()) {
                throw GradleException(
                    failures.joinToString("\n", "Failed to fetch ${failures.size} artifact(s):\n") { (request, result) ->
                        "  ${request.first}: ${result.exceptionOrNull()?.message}"
                    }
                )
            }
        }
    }

    private fun parse(entry: String): Pair<String, String?> {
        val suffix = entry.substringAfterLast('#', "")
        return if (SHA256.matches(suffix)) entry.substringBeforeLast('#') to suffix else entry to null
    }

    private companion object {
        val SHA256 = Regex("[0-9a-fA-F]{64}")
    }
}
