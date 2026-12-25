package stride

import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.configure

/**
 * Fails when a debug-only module (the demo scenarios, their switch and their `stride://debug` link) is on the release
 * runtime classpath, whatever pulled it in.
 */
@CacheableTask
abstract class CheckReleaseModulesTask : DefaultTask() {
    /** Paths of every project on the release runtime classpath. */
    @get:Input
    abstract val modules: SetProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val found = modules.get()
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText(found.sorted().joinToString("\n"))
        }
        // An empty classpath would make this check pass for the wrong reason.
        if (":core:data" !in found) throw GradleException("The release classpath was not read: no :core:data in $found")
        val debugOnly = debugModulesIn(found)
        if (debugOnly.isNotEmpty()) throw GradleException("Debug-only modules in the release build: $debugOnly")
    }

    companion object {
        /** Modules that must never be in a release build, directly or through another module. */
        val DEBUG_ONLY_MODULES = setOf(":feature:debug")

        /** The debug-only modules among [releaseModules], sorted. */
        fun debugModulesIn(releaseModules: Set<String>): List<String> = releaseModules.filter { it in DEBUG_ONLY_MODULES }.sorted()
    }
}

/** Every project reachable from [root], by path. */
private fun projectPaths(root: ResolvedComponentResult): Set<String> {
    val seen = HashSet<ResolvedComponentResult>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        val component = queue.removeFirst()
        if (!seen.add(component)) continue
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
    }
    return seen.mapNotNull { (it.id as? ProjectComponentIdentifier)?.projectPath }.toSet()
}

/** Registers `checkReleaseModules` on the app and wires it into `check`. */
internal fun Project.configureReleaseModuleCheck() {
    val task = tasks.register("checkReleaseModules", CheckReleaseModulesTask::class.java) {
        group = "verification"
        description = "Fails when a debug-only module is in the release build."
        report.set(layout.buildDirectory.file("reports/release-modules.txt"))
    }
    extensions.configure<ApplicationAndroidComponentsExtension> {
        onVariants(selector().withBuildType("release")) { variant ->
            val root = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent
            task.configure { modules.set(root.map(::projectPaths)) }
        }
    }
    tasks.named("check").configure { dependsOn(task) }
}
