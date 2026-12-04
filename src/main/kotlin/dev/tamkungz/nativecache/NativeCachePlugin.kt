package dev.tamkungz.nativecache

import org.gradle.api.Plugin
import org.gradle.api.Project
import java.io.File

class NativeCachePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = project.extensions.create("nativeCache", NativeCacheExtension::class.java)
        extension.cacheDir.convention(
            project.layout.dir(project.provider { File(System.getProperty("user.home"), ".native-cache") })
        )
        extension.concurrency.convention(8)

        project.tasks.register("nativeFetch", NativeFetchTask::class.java) {
            group = "native cache"
            description = "Downloads the listed artifacts into the native content-addressed cache."
            cacheDir.set(extension.cacheDir)
            concurrency.set(extension.concurrency)
        }
    }
}
