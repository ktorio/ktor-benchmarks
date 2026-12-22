package benchmarks.client

import benchmarks.AllocationData
import benchmarks.AllocationTracker
import benchmarks.BaseAllocationTest
import benchmarks.utils.client
import benchmarks.utils.measureAllocations
import io.ktor.client.*
import io.ktor.client.plugins.compression.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.utils.io.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals

class Http1ClientCallAllocationTest : BaseAllocationTest() {

    // Should be used only inside a runAllocationTest block
    private lateinit var client: HttpClient
    private var configureClient: HttpClientConfig<*>.() -> Unit = {}

    private fun configureClient(block: HttpClientConfig<*>.() -> Unit) {
        configureClient = block
    }

    @ParameterizedTest
    @ValueSource(strings = ["CIO", "Apache", "OkHttp", "Java"])
    fun helloWorldFootprint(engine: String) {
        runAllocationTest(engine, "client/helloWorld[$engine]") {
            val response = client.get("/benchmarks/hello")
            assertEquals(HttpStatusCode.OK, response.status)
            response.bodyAsText()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["CIO", "Apache", "OkHttp", "Java"])
    fun fileResponseFootprint(engine: String) {
        runAllocationTest(engine, "client/fileResponse[$engine]") {
            val response = client.get("/index.html")
            assertEquals(HttpStatusCode.OK, response.status)
            response.bodyAsText()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["CIO", "Apache", "OkHttp", "Java"])
    fun streamingRoundTripFootprint(engine: String) {
        val chunk = ByteArray(16 * 1024) { it.toByte() }
        runAllocationTest(engine, "client/streamingRoundTrip[$engine]") {
            client.preparePost("/benchmarks/echo") {
                setBody(object : OutgoingContent.WriteChannelContent() {
                    override val contentType: ContentType = ContentType.Application.OctetStream
                    override val contentLength: Long = STREAM_SIZE.toLong()

                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        repeat(STREAM_SIZE / chunk.size) { channel.writeFully(chunk) }
                    }
                })
            }.execute { response ->
                assertEquals(HttpStatusCode.OK, response.status)
                assertEquals(STREAM_SIZE.toLong(), response.bodyAsChannel().discard())
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["CIO", "Apache", "OkHttp", "Java"])
    fun gzipDecodedResponseFootprint(engine: String) {
        configureClient {
            install(ContentEncoding) { gzip() }
        }

        runAllocationTest(engine, "client/gzipDecodedResponse[$engine]") {
            val response = client.get("/benchmarks/gzip?size=$TEST_FILE_SIZE")
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(listOf("gzip"), response.appliedDecoders)
            assertEquals(TEST_FILE_SIZE, response.bodyAsBytes().size)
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

private const val MB = 1024 * 1024
private const val TEST_FILE_SIZE = 2 * MB
private const val STREAM_SIZE = 512 * 1024
