package skillbench.orchestrator

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import skillbench.error.BackendError
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val logger = KotlinLogging.logger {}

// Shared orchestrator wrapper over the HTTP API: POST JSON with retries on transient failures
// (429/5xx and network errors); other 4xx — an immediate BackendError with the message from the body.
// The error format {"error": {"message": ...}} is the same for Anthropic and OpenAI-compatible APIs.
abstract class HttpApiOrchestrator(
    private val provider: String,
    private val requestTimeoutSeconds: Long,
    private val maxRetries: Int,
) : Orchestrator {

    protected val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    protected fun postJsonWithRetry(url: String, headers: Map<String, String>, body: String): String {
        var lastError: BackendError? = null
        repeat(maxRetries + 1) { attempt ->
            if (attempt > 0) {
                val delaySeconds = 1L shl (attempt - 1)
                logger.warn { "[$provider] retry $attempt/$maxRetries in ${delaySeconds}s: ${lastError?.message}" }
                Thread.sleep(delaySeconds * 1000)
            }
            try {
                return postOnce(url, headers, body)
            } catch (e: RetryableApiError) {
                lastError = BackendError(e.message ?: "[$provider] временная ошибка API", e)
            } catch (e: IOException) {
                lastError = BackendError("[$provider] сетевая ошибка при вызове $url: ${e.message}", e)
            }
        }
        throw lastError ?: BackendError("[$provider] API недоступен: $url")
    }

    private fun postOnce(url: String, headers: Map<String, String>, body: String): String {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(requestTimeoutSeconds))
            .header("content-type", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        val status = response.statusCode()
        if (status == 200) return response.body()

        val description = "[$provider] API вернул $status: ${parseErrorMessage(response.body())}"
        if (status == 429 || status >= 500) throw RetryableApiError(description)
        throw BackendError(description)
    }

    private fun parseErrorMessage(body: String): String =
        runCatching {
            json.decodeFromString(ErrorEnvelope.serializer(), body).error?.message
        }.getOrNull() ?: body.take(500)

    private class RetryableApiError(message: String) : RuntimeException(message)
}

@Serializable
internal data class ErrorEnvelope(
    val error: ApiError? = null,
)

@Serializable
internal data class ApiError(
    val type: String? = null,
    val message: String? = null,
)
