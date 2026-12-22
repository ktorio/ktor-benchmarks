package allocations

import org.gradle.api.Project
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.kotlin.dsl.newInstance
import org.gradle.process.CommandLineArgumentProvider

fun Project.createAllocationBaselineProvider(ktorVersion: Provider<String>): CommandLineArgumentProvider {
    return objects.newInstance<AllocationBaselineArgumentProvider>().apply {
        explicitBaseline.set(providers.gradleProperty("allocationBaseline"))
        version.set(ktorVersion)
    }
}

private abstract class AllocationBaselineArgumentProvider : CommandLineArgumentProvider {
    @get:Input
    @get:Optional
    abstract val explicitBaseline: Property<String>

    @get:Input
    abstract val version: Property<String>

    override fun asArguments(): Iterable<String> {
        val baseline = explicitBaseline.orNull?.let(::normalizeAllocationBaseline)
            ?: deriveAllocationBaseline(version.get())
        return listOf("-Dallocation.baseline=${baseline}")
    }
}

internal fun deriveAllocationBaseline(
    ktorVersion: String,
): String {
    val version = Regex("^(\\d+)\\.\\d+\\.(\\d+)").find(ktorVersion)
    val majorVersion = version?.groupValues?.get(1)?.toInt()
    val patchVersion = version?.groupValues?.get(2)?.toInt()
    check(majorVersion != null && patchVersion != null && patchVersion != 0) {
        val majorHint = majorVersion?.toString() ?: "MAJOR"
        "Cannot infer an allocation baseline from Ktor version '$ktorVersion'. " +
                "Set the allocationBaseline Gradle property to 'main' or 'release-$majorHint.x'."
    }
    return releaseAllocationBaseline(majorVersion)
}

private fun baselineForBranch(branch: String?): String? {
    val normalizedBranch = branch?.removePrefix("refs/heads/")
    if (normalizedBranch == "main") return "main"

    val majorVersion = normalizedBranch
        ?.let { Regex("^release/(\\d+)\\.x$").matchEntire(it) }
        ?.groupValues
        ?.get(1)
        ?.toInt()
    return majorVersion?.let(::releaseAllocationBaseline)
}

private fun releaseAllocationBaseline(majorVersion: Int): String = "release-$majorVersion.x"

internal fun normalizeAllocationBaseline(baseline: String): String {
    val normalizedBaseline = baselineForBranch(baseline) ?: baseline
    require(normalizedBaseline == "main" || Regex("^release-\\d+\\.x$").matches(normalizedBaseline)) {
        "Unsupported allocation baseline '$baseline'. Expected 'main', 'release/MAJOR.x', or 'release-MAJOR.x'."
    }
    return normalizedBaseline
}
