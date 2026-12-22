package benchmarks.client

import benchmarks.AllocationData
import benchmarks.AllocationTracker
import benchmarks.BaseAllocationTest
import benchmarks.utils.client
import benchmarks.utils.measureAllocations
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import org.junit.jupiter.api.Test
import samples.JsonMessage
import kotlin.test.assertEquals

/**
 * Measures common client plugin configurations using CIO over HTTP/1.1.
 * Totals include the complete request/response cycle, not isolated plugin overhead.
 */
class ClientPluginAllocationTest : BaseAllocationTest() {

    // Should be used only inside a runAllocationTest block
    private lateinit var client: HttpClient
    private var configureClient: HttpClientConfig<*>.() -> Unit = {}

    private fun configureClient(block: HttpClientConfig<*>.() -> Unit) {
        configureClient = block
    }

    @Test
    fun jsonRoundTripFootprint() {
        configureClient {
            install(ContentNegotiation) { json() }
        }

        val message = JsonMessage("Hello, World!", 42)
        runAllocationTest("CIO", "client-plugins/jsonRoundTrip") {
            val response = client.post("/benchmarks/echo") {
                contentType(ContentType.Application.Json)
                setBody(message)
            }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(message, response.body<JsonMessage>())
        }
    }

    override suspend fun measureEngineRequest(
        engine: String,
        requestCount: Long,
        block: suspend () -> Unit
    ): AllocationData {
        return AllocationTracker.measureAllocations(
            count = requestCount,
            prepare = { client = client(engine, configureClient) },
            cleanup = { client.close() },
            block = { block() },
        )
    }
}
