package benchmarks

import io.ktor.http.*
import io.ktor.server.engine.*
import io.ktor.server.http.content.*
import io.ktor.server.netty.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Path
import kotlin.io.path.*

private val BASELINE_DIRECTORY = Path("allocations")
private val BUILD_ALLOCATIONS_DIRECTORY = Path("build/allocations")

fun main() {
    val port = 8082
    embeddedServer(Netty, port = port) {
        routing {
            staticPaths("/", Path("report"))
            staticPaths("/allocations", BASELINE_DIRECTORY)
            staticPaths("/build/allocations", BUILD_ALLOCATIONS_DIRECTORY)

            get("/reports") {
                val directories = BASELINE_DIRECTORY.listDirectories()
                    .plusElement(BUILD_ALLOCATIONS_DIRECTORY)
                    .filter { it.isDirectory() }
                call.respondText(Json.encodeToString(buildReportIndex(directories)), ContentType.Application.Json)
            }
        }

        println(
            """
            Classes: http://localhost:$port/previewClasses.html
            Sites:   http://localhost:$port/previewSites.html
        """.trimIndent()
        )
    }.start(wait = true)
}

private fun buildReportIndex(snapshotDirectories: List<Path>): Map<String, List<ReportEntry>> = buildMap {
    for (snapshotDirectory in snapshotDirectories) {
        val snapshot = "/${snapshotDirectory.invariantSeparatorsPathString}"
        for (group in snapshotDirectory.listDirectories()) {
            for (file in group.walk().filter(Path::isReportFile)) {
                val relativePath = file.relativeTo(group)
                val protocol = when (relativePath.parent?.toString()) {
                    null -> "http1"
                    "http2" -> "http2"
                    else -> continue
                }
                val (scenario, engine) = parseReportName(file.nameWithoutExtension)
                getOrPut(group.name) { mutableListOf() }.add(
                    ReportEntry(
                        snapshot = snapshot,
                        protocol = protocol,
                        scenario = scenario,
                        engine = engine,
                        path = "$snapshot/${group.name}/${relativePath.invariantSeparatorsPathString}",
                    )
                )
            }
        }
    }
}.sortedWithValuesBy { it.path }

@Serializable
internal data class ReportEntry(
    val snapshot: String,
    val protocol: String,
    val scenario: String,
    val engine: String,
    val path: String,
)

private fun <T, R : Comparable<R>> Map<String, List<T>>.sortedWithValuesBy(selector: (T) -> R) =
    mapValues { (_, values) -> values.sortedBy(selector) }.toSortedMap()

private fun Path.listDirectories() = listDirectoryEntries().filter(Path::isDirectory)
private fun Path.isReportFile() = extension == "json" && !name.endsWith("_sites.json")

private fun parseReportName(name: String): Pair<String, String> =
    name.substringBefore('[') to name.substringAfter('[', "").removeSuffix("]")
