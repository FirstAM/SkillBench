package skillbench.health

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.config.ClientType
import skillbench.config.OrchestratorConfig
import skillbench.error.BackendError
import skillbench.orchestrator.AnthropicApiOrchestrator
import skillbench.orchestrator.OpenAiApiOrchestrator
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val logger = KotlinLogging.logger {}

// Checks the orchestrator API (judge/tuner) before a run: if the client is an HTTP API,
// we make sure the server responds, otherwise the harness will run all cases in vain and the run
// will fail only on the first judge call. Any HTTP response is considered "alive"
// (not everyone has a /health endpoint); what matters is reachability itself. Always executed,
// not only in debug mode. Agent clients (claude-code/opencode) are not checked.
class OrchestratorApiCheck(
    private val requestTimeoutSeconds: Long = 5,
) {
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(requestTimeoutSeconds))
        .build()

    fun verify(config: OrchestratorConfig) {
        val defaultBaseUrl = when (config.client) {
            ClientType.ANTHROPIC_API -> AnthropicApiOrchestrator.DEFAULT_BASE_URL
            ClientType.OPENAI_API -> OpenAiApiOrchestrator.DEFAULT_BASE_URL
            else -> return
        }
        val baseUrl = config.options.baseUrl ?: defaultBaseUrl

        logger.info { "[health] checking orchestrator API: $baseUrl" }

        val request = HttpRequest.newBuilder(URI.create(baseUrl))
            .timeout(Duration.ofSeconds(requestTimeoutSeconds))
            .GET()
            .build()
        val reachable = runCatching { client.send(request, HttpResponse.BodyHandlers.discarding()) }.isSuccess
        if (!reachable) {
            throw BackendError(
                "API оркестратора недоступен ($baseUrl). Проверь сеть/сервер: для локального " +
                    "claude-proxy — ./gradlew :claude-proxy:run; либо поправь orchestrator.options.base_url.",
            )
        }

        logger.info { "[health] orchestrator API is up: $baseUrl" }
    }
}
