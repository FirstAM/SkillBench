package skillbench.health

import com.sun.net.httpserver.HttpServer
import skillbench.config.ClientType
import skillbench.config.OrchestratorConfig
import skillbench.config.OrchestratorOptions
import skillbench.error.BackendError
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertFailsWith

class OrchestratorApiCheckTest {

    @Test
    fun throwsWhenCustomBaseUrlUnreachable() {
        val config = apiConfig(baseUrl = "http://localhost:1")
        assertFailsWith<BackendError> { OrchestratorApiCheck(requestTimeoutSeconds = 1).verify(config) }
    }

    @Test
    fun skipsAgentClients() {
        val config = OrchestratorConfig(
            client = ClientType.CLAUDE_CODE,
            model = "sonnet",
            options = OrchestratorOptions(baseUrl = "http://localhost:1"),
        )
        OrchestratorApiCheck(requestTimeoutSeconds = 1).verify(config)
    }

    @Test
    fun acceptsAnyHttpResponseAsReachable() {
        val server = HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/") { exchange ->
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            }
            start()
        }
        try {
            OrchestratorApiCheck(requestTimeoutSeconds = 1)
                .verify(apiConfig(baseUrl = "http://localhost:${server.address.port}"))
        } finally {
            server.stop(0)
        }
    }

    private fun apiConfig(baseUrl: String?) = OrchestratorConfig(
        client = ClientType.ANTHROPIC_API,
        model = "sonnet",
        options = OrchestratorOptions(baseUrl = baseUrl),
    )
}
