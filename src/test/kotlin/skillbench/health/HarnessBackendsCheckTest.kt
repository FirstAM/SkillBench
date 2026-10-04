package skillbench.health

import com.sun.net.httpserver.HttpServer
import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.config.HarnessOptions
import skillbench.error.BackendError
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertFailsWith

class HarnessBackendsCheckTest {

    @Test
    fun skipsHarnessesWithoutBackend() {
        // No base_url and not an ollama-cpp model — the client talks to its native API, no check.
        verifyHarnessBackends(listOf(harness(model = "claude-opus-4-8", baseUrl = null)))
    }

    @Test
    fun throwsWhenLocalModelServerUnreachable() {
        assertFailsWith<BackendError> {
            verifyHarnessBackends(listOf(harness(model = "ollama-cpp/gemma", baseUrl = "http://localhost:1")))
        }
    }

    @Test
    fun throwsForAnyClientWithBaseUrlWhenServerUnreachable() {
        // claude-code with a bare model id and base_url must be checked too.
        assertFailsWith<BackendError> {
            verifyHarnessBackends(
                listOf(harness(model = "gemma", baseUrl = "http://localhost:1", client = ClientType.CLAUDE_CODE)),
            )
        }
    }

    @Test
    fun passesWhenCustomBaseUrlServesRequiredModels() {
        withServer(status = 200, body = """{"models":[{"name":"gemma.gguf","model":"gemma.gguf"}]}""") { baseUrl ->
            verifyHarnessBackends(
                listOf(
                    harness(model = "ollama-cpp/gemma", baseUrl = baseUrl),
                    harness(model = "gemma", baseUrl = baseUrl, client = ClientType.CLAUDE_CODE),
                ),
            )
        }
    }

    @Test
    fun passesOnReachabilityWhenModelsEndpointMissing() {
        // A gateway without /v1/models: reachable is enough, the model list check is skipped.
        withServer(status = 404, body = "not found") { baseUrl ->
            verifyHarnessBackends(listOf(harness(model = "gemma", baseUrl = baseUrl, client = ClientType.CLAUDE_CODE)))
        }
    }

    private fun withServer(status: Int, body: String, block: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/v1/models") { exchange ->
                val bytes = body.encodeToByteArray()
                exchange.responseHeaders.add("content-type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try {
            block("http://localhost:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    private fun harness(model: String, baseUrl: String?, client: ClientType = ClientType.OPENCODE) = HarnessConfig(
        client = client,
        model = model,
        options = HarnessOptions(baseUrl = baseUrl),
    )
}
