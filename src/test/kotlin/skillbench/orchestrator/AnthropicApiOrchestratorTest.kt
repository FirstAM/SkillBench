package skillbench.orchestrator

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import skillbench.error.BackendError
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnthropicApiOrchestratorTest {

    private lateinit var server: HttpServer

    @AfterTest
    fun tearDown() {
        if (::server.isInitialized) server.stop(0)
    }

    @Test
    fun returnsTextFromContentBlocks() {
        startServer { _, _ ->
            200 to """{"content":[{"type":"text","text":"Hello "},{"type":"text","text":"world"}],"stop_reason":"end_turn"}"""
        }

        assertEquals("Hello world", orchestrator().complete("hi"))
    }

    @Test
    fun throwsBackendErrorWithApiMessageOnClientError() {
        startServer { _, _ ->
            400 to """{"type":"error","error":{"type":"invalid_request_error","message":"bad model"}}"""
        }

        val error = assertFailsWith<BackendError> { orchestrator().complete("hi") }
        assertTrue(error.message!!.contains("400"))
        assertTrue(error.message!!.contains("bad model"))
    }

    @Test
    fun retriesOnOverloadedThenSucceeds() {
        val calls = AtomicInteger()
        startServer { _, _ ->
            if (calls.incrementAndGet() == 1) {
                529 to """{"type":"error","error":{"type":"overloaded_error","message":"overloaded"}}"""
            } else {
                200 to """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""
            }
        }

        assertEquals("ok", orchestrator().complete("hi"))
        assertEquals(2, calls.get())
    }

    @Test
    fun sendsOutputFormatAndBetaHeaderOnlyWhenSchemaProvided() {
        val lastBody = AtomicReference<String>()
        val lastBeta = AtomicReference<String?>()
        startServer { body, beta ->
            lastBody.set(body)
            lastBeta.set(beta)
            200 to """{"content":[{"type":"text","text":"{}"}],"stop_reason":"end_turn"}"""
        }
        val schema = buildJsonObject { put("type", "object") }

        orchestrator().complete("hi", schema)
        assertTrue(""""output_format"""" in lastBody.get(), "со схемой должен уходить output_format")
        assertEquals("structured-outputs-2025-11-13", lastBeta.get())

        orchestrator().complete("hi")
        assertTrue("output_format" !in lastBody.get(), "без схемы output_format не отправляется")
        assertNull(lastBeta.get(), "без схемы beta-заголовок не отправляется")
    }

    @Test
    fun resolvesModelAliases() {
        assertEquals("claude-sonnet-5", resolveAnthropicModel("sonnet"))
        assertEquals("claude-opus-4-8", resolveAnthropicModel("opus"))
        assertEquals("claude-opus-4-8", resolveAnthropicModel("claude-opus-4-8"))
    }

    private fun orchestrator() = AnthropicApiOrchestrator(
        model = "sonnet",
        apiKey = "test-key",
        baseUrl = "http://localhost:${server.address.port}",
        maxRetries = 1,
    )

    private fun startServer(handler: (String, String?) -> Pair<Int, String>) {
        server = HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/v1/messages") { exchange ->
                val requestBody = exchange.requestBody.readBytes().decodeToString()
                val (status, body) = handler(requestBody, exchange.requestHeaders.getFirst("anthropic-beta"))
                val bytes = body.encodeToByteArray()
                exchange.responseHeaders.add("content-type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
    }
}
