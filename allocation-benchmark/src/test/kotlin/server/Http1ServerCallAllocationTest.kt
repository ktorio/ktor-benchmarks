package benchmarks.server

import benchmarks.AllocationData
import benchmarks.AllocationTracker
import benchmarks.BaseAllocationTest
import benchmarks.utils.measureAllocations
import benchmarks.utils.startServer
import io.ktor.server.engine.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import samples.JsonMessage
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals

class Http1ServerCallAllocationTest : BaseAllocationTest() {

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty", "CIO"])
    fun helloWorldFootprint(engine: String) {
        runAllocationTest(
            engine,
            "server/helloWorld[$engine]",
            block = endpoint("/hello"),
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty", "CIO"])
    fun fileResponseFootprint(engine: String) {
        runAllocationTest(
            engine,
            "server/fileResponse[$engine]",
            block = endpoint("/"),
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty", "CIO"])
    fun jsonRoundTripFootprint(engine: String) {
        val message = JsonMessage("Hello, World!", 42)
        val body = Json.encodeToString(message)
        val request = createRequest("/json") {
            header("Content-Type", "application/json")
            POST(HttpRequest.BodyPublishers.ofString(body))
        }
        val bodyHandler = HttpResponse.BodyHandlers.ofString()

        runAllocationTest(engine, "server/jsonRoundTrip[$engine]") {
            val response = client.send(request, bodyHandler)
            assertEquals(200, response.statusCode())
            assertEquals(body, response.body())
        }
    }

    private fun endpoint(path: String): () -> Unit {
        val request = createRequest(path)
        return { makeRequest(request) }
    }

    override suspend fun measureEngineRequest(
        engine: String,
        requestCount: Long,
        block: suspend () -> Unit
    ): AllocationData {
        lateinit var server: EmbeddedServer<*, *>

        return AllocationTracker.measureAllocations(
            count = requestCount,
            prepare = { server = startServer(engine) },
            cleanup = { server.stop(1000, 5000) },
            block = { block() },
        )
    }
}
