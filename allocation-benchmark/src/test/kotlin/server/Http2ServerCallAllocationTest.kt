package benchmarks.server

import benchmarks.AllocationData
import benchmarks.AllocationTracker
import benchmarks.BaseAllocationTest
import benchmarks.utils.measureAllocations
import benchmarks.utils.startHttp2Server
import io.ktor.server.engine.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import samples.JsonMessage
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals

/**
 * Same endpoints as [Http1ServerCallAllocationTest], but served over HTTP/2 with TLS.
 * CIO is excluded, as it supports neither TLS nor HTTP/2 on the server side.
 */
class Http2ServerCallAllocationTest : BaseAllocationTest() {

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty"])
    fun helloWorldFootprint(engine: String) {
        runAllocationTest(
            engine,
            "server/http2/helloWorld[$engine]",
            block = endpoint("/hello"),
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty"])
    fun fileResponseFootprint(engine: String) {
        runAllocationTest(
            engine,
            "server/http2/fileResponse[$engine]",
            block = endpoint("/"),
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["Jetty", "Tomcat", "Netty"])
    fun jsonRoundTripFootprint(engine: String) {
        val message = JsonMessage("Hello, World!", 42)
        val body = Json.encodeToString(message)
        val request = createHttp2Request("/json") {
            header("Content-Type", "application/json")
            POST(HttpRequest.BodyPublishers.ofString(body))
        }
        val bodyHandler = HttpResponse.BodyHandlers.ofString()

        runAllocationTest(engine, "server/http2/jsonRoundTrip[$engine]") {
            val response = http2Client.send(request, bodyHandler)
            assertEquals(HttpClient.Version.HTTP_2, response.version())
            assertEquals(200, response.statusCode())
            assertEquals(body, response.body())
        }
    }

    private fun endpoint(path: String): () -> Unit {
        val request = createHttp2Request(path)
        return { makeHttp2Request(request) }
    }

    override suspend fun measureEngineRequest(
        engine: String,
        requestCount: Long,
        block: suspend () -> Unit
    ): AllocationData {
        lateinit var server: EmbeddedServer<*, *>

        return AllocationTracker.measureAllocations(
            count = requestCount,
            prepare = { server = startHttp2Server(engine) },
            cleanup = { server.stop(1000, 5000) },
            block = { block() },
        )
    }
}
