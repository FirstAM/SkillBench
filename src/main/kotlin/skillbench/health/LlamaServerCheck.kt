package skillbench.health

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import skillbench.config.HarnessConfig
import skillbench.error.BackendError
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val logger = KotlinLogging.logger {}

private const val OLLAMA_CPP_PREFIX = "ollama-cpp/"

const val DEFAULT_LOCAL_MODELS_BASE_URL = "http://localhost:8080"

// The model server a harness depends on: an explicit options.base_url, or the default local
// llama-server for ollama-cpp/* models. Null — the client talks to its native API, nothing to check.
private fun backendBaseUrl(harness: HarnessConfig): String? =
    harness.options.baseUrl
        ?: DEFAULT_LOCAL_MODELS_BASE_URL.takeIf { harness.model.startsWith(OLLAMA_CPP_PREFIX) }

// Model id without the provider prefix ("ollama-cpp/gemma" -> "gemma", bare ids stay as is).
private fun modelId(model: String): String = model.substringAfter('/', missingDelimiterValue = model)

// Health check of harness backends before a run: every harness with a model server must see it up;
// when the server exposes /v1/models, the required model ids are verified too (a gateway without
// /v1/models passes on reachability alone).
fun verifyHarnessBackends(harnesses: List<HarnessConfig>) {
    harnesses
        .mapNotNull { harness -> backendBaseUrl(harness)?.let { it to modelId(harness.model) } }
        .groupBy({ it.first }, { it.second })
        .forEach { (baseUrl, models) ->
            LlamaServerCheck(url = "$baseUrl/v1/models").verify(models.distinct())
        }
}

class LlamaServerCheck(
    private val url: String = "http://localhost:8080/v1/models",
    private val requestTimeoutSeconds: Long = 5,
) {
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(requestTimeoutSeconds))
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun verify(requiredModels: List<String>) {
        logger.info { "[health] checking model server: $url" }

        val response = fetchModels()
            ?: throw BackendError("модельный сервер недоступен ($url). Подними llama-server перед прогоном или проверь harness options.base_url.")

        if (response.statusCode() != 200) {
            logger.info { "[health] model server is reachable, but /v1/models returned HTTP ${response.statusCode()} — skipping the model list check" }
            return
        }

        val serverIds = parseModelIds(response.body())
        val missing = requiredModels.filter { required -> serverIds.none { matches(it, required) } }
        if (missing.isNotEmpty()) {
            throw BackendError(
                "на модельном сервере нет нужных моделей: ${missing.joinToString(", ")} " +
                    "(есть: ${serverIds.joinToString(", ")})",
            )
        }

        logger.info { "[health] model server is up, required models present: ${requiredModels.joinToString(", ")}" }
    }

    // Match by model name: exact, without .gguf, or by the basename of the full path.
    private fun matches(serverId: String, required: String): Boolean =
        serverId == required ||
            serverId.removeSuffix(".gguf") == required ||
            serverId.substringAfterLast('/').removeSuffix(".gguf") == required

    private fun parseModelIds(body: String): List<String> =
        runCatching {
            json.decodeFromString(LocalModelsResponse.serializer(), body).modelIds()
        }.getOrDefault(emptyList())

    // Null — the server is unreachable; a non-200 response still means it is alive.
    private fun fetchModels(): HttpResponse<String>? {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(requestTimeoutSeconds))
            .GET()
            .build()
        return runCatching { client.send(request, HttpResponse.BodyHandlers.ofString()) }.getOrNull()
    }
}
