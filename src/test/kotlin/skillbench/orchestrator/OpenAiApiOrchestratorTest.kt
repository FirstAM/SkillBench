package skillbench.orchestrator

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import skillbench.error.BackendError
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiApiOrchestratorTest {

    private lateinit var server: HttpServer

    @AfterTest
    fun tearDown() {
        if (::server.isInitialized) server.stop(0)
    }

    @Test
    fun returnsContentOfFirstChoice() {
        startServer { _, _ ->
            200 to """{"choices":[{"message":{"role":"assistant","content":"answer"},"finish_reason":"stop"}]}"""
        }

        assertEquals("answer", orchestrator(apiKey = null).complete("hi"))
    }

    @Test
    fun sendsBearerHeaderOnlyWhenKeyProvided() {
        val authHeader = AtomicReference<String?>()
        startServer { auth, _ ->
            authHeader.set(auth)
            200 to """{"choices":[{"message":{"content":"ok"}}]}"""
        }

        orchestrator(apiKey = null).complete("hi")
        assertNull(authHeader.get(), "без ключа заголовок Authorization не отправляется")

        orchestrator(apiKey = "secret").complete("hi")
        assertEquals("Bearer secret", authHeader.get())
    }

    @Test
    fun throwsBackendErrorWithApiMessageOnClientError() {
        startServer { _, _ ->
            401 to """{"error":{"message":"Invalid API key","type":"invalid_request_error"}}"""
        }

        val error = assertFailsWith<BackendError> { orchestrator(apiKey = "bad").complete("hi") }
        assertTrue(error.message!!.contains("401"))
        assertTrue(error.message!!.contains("Invalid API key"))
    }

    @Test
    fun sendsResponseFormatOnlyWhenSchemaProvided() {
        val lastBody = AtomicReference<String>()
        startServer { _, body ->
            lastBody.set(body)
            200 to """{"choices":[{"message":{"content":"{}"}}]}"""
        }
        val schema = buildJsonObject { put("type", "object") }

        orchestrator(apiKey = null).complete("hi", schema)
        assertTrue(""""response_format"""" in lastBody.get(), "со схемой должен уходить response_format")
        assertTrue(""""json_schema"""" in lastBody.get())
        assertTrue(""""strict":true""" in lastBody.get())

        orchestrator(apiKey = null).complete("hi")
        assertTrue("response_format" !in lastBody.get(), "без схемы response_format не отправляется")
    }

    private fun orchestrator(apiKey: String?) = OpenAiApiOrchestrator(
        model = "custom-model",
        apiKey = apiKey,
        baseUrl = "http://localhost:${server.address.port}/v1",
        maxRetries = 0,
    )

    private fun startServer(handler: (String?, String) -> Pair<Int, String>) {
        server = HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/v1/chat/completions") { exchange ->
                val requestBody = exchange.requestBody.readBytes().decodeToString()
                val (status, body) = handler(exchange.requestHeaders.getFirst("Authorization"), requestBody)
                val bytes = body.encodeToByteArray()
                exchange.responseHeaders.add("content-type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
    }
}
