package skillbench.proxy

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.system.measureTimeMillis

// Local LLM API proxy on top of the claude CLI.
// Contracts: Anthropic Messages (POST /v1/messages) and OpenAI Chat Completions
// (POST /v1/chat/completions). Purpose — integration testing of API clients
// (skillbench anthropic-api / openai-api with base_url pointing to this server) without API keys:
// authorization headers are ignored, the CLI doesn't support max_tokens. Not for production.
//
// Run: claude-proxy [anthropic|openai|both] [port]   (default both, 8090)
fun main(args: Array<String>) {
    startProxy(args, "CLAUDE_PROXY_PORT", 8090, "0.0.0.0") { proxyModule(it, ClaudeCliRunner()) }
}

fun Application.proxyModule(contract: Contract = Contract.BOTH, runner: CompletionRunner) {
    proxyRoutes(contract) { call, endpoint ->
        when (endpoint) {
            Endpoint.MESSAGES -> handleAnthropic(call, runner)
            Endpoint.CHAT -> handleOpenAi(call, runner)
            Endpoint.RESPONSES -> handleResponses(call, runner)
        }
    }
}

// --- Anthropic Messages ---

private suspend fun handleAnthropic(call: ApplicationCall, runner: CompletionRunner) {
    val request = runCatching { call.receive<MessagesRequest>() }.getOrElse {
        call.respondAnthropicError(HttpStatusCode.BadRequest, "invalid_request_error", "невалидное тело запроса: ${it.message}")
        return
    }
    if (request.messages.isEmpty()) {
        call.respondAnthropicError(HttpStatusCode.BadRequest, "invalid_request_error", "messages не должен быть пустым")
        return
    }

    val prompt = buildPrompt(request)
    call.application.environment.log.info("[proxy][anthropic] model=${request.model}, prompt ${prompt.length} chars")

    try {
        val answer: String
        val elapsedMs = measureTimeMillis {
            answer = withContext(Dispatchers.IO) { runner.complete(request.model, prompt) }
        }
        call.application.environment.log.info("[proxy][anthropic] done in ${elapsedMs.asSeconds()}")
        call.respond(
            MessagesResponse(
                id = "msg_proxy_${UUID.randomUUID()}",
                model = request.model,
                content = listOf(TextBlock(text = answer)),
            ),
        )
    } catch (e: CliTimeoutException) {
        call.respondAnthropicError(HttpStatusCode.GatewayTimeout, "api_error", e.message ?: "таймаут CLI")
    } catch (e: CliFailedException) {
        call.respondAnthropicError(HttpStatusCode.InternalServerError, "api_error", e.message ?: "ошибка CLI")
    }
}

private suspend fun ApplicationCall.respondAnthropicError(status: HttpStatusCode, type: String, message: String) {
    respond(status, ErrorResponse(error = ErrorBody(type = type, message = message)))
}

// --- OpenAI Chat Completions ---

private suspend fun handleOpenAi(call: ApplicationCall, runner: CompletionRunner) {
    val request = runCatching { call.receive<ChatCompletionRequest>() }.getOrElse {
        call.respondOpenAiError(HttpStatusCode.BadRequest, "invalid_request_error", "невалидное тело запроса: ${it.message}")
        return
    }
    if (request.messages.none { it.role != "system" }) {
        call.respondOpenAiError(HttpStatusCode.BadRequest, "invalid_request_error", "messages должен содержать хотя бы одну реплику кроме system")
        return
    }

    val prompt = buildChatPrompt(request)
    call.application.environment.log.info("[proxy][openai] model=${request.model}, prompt ${prompt.length} chars")

    try {
        val answer: String
        val elapsedMs = measureTimeMillis {
            answer = withContext(Dispatchers.IO) { runner.complete(request.model, prompt) }
        }
        call.application.environment.log.info("[proxy][openai] done in ${elapsedMs.asSeconds()}")
        call.respond(
            ChatCompletionResponse(
                id = "chatcmpl-proxy-${UUID.randomUUID()}",
                created = System.currentTimeMillis() / 1000,
                model = request.model,
                choices = listOf(ChatChoice(message = ChatResponseMessage(content = answer))),
            ),
        )
    } catch (e: CliTimeoutException) {
        call.respondOpenAiError(HttpStatusCode.GatewayTimeout, "api_error", e.message ?: "таймаут CLI")
    } catch (e: CliFailedException) {
        call.respondOpenAiError(HttpStatusCode.InternalServerError, "api_error", e.message ?: "ошибка CLI")
    }
}

// --- OpenAI Responses ---

private suspend fun handleResponses(call: ApplicationCall, runner: CompletionRunner) {
    val request = runCatching { call.receive<ResponsesRequest>() }.getOrElse {
        call.respondOpenAiError(HttpStatusCode.BadRequest, "invalid_request_error", "невалидное тело запроса: ${it.message}")
        return
    }
    val prompt = buildResponsesPrompt(request)
    if (prompt.isBlank()) {
        call.respondOpenAiError(HttpStatusCode.BadRequest, "invalid_request_error", "input не должен быть пустым")
        return
    }
    call.application.environment.log.info("[proxy][responses] model=${request.model}, prompt ${prompt.length} chars")

    try {
        val answer: String
        val elapsedMs = measureTimeMillis {
            answer = withContext(Dispatchers.IO) { runner.complete(request.model, prompt) }
        }
        call.application.environment.log.info("[proxy][responses] done in ${elapsedMs.asSeconds()}")
        call.respond(
            ResponsesResponse(
                id = "resp_proxy_${UUID.randomUUID()}",
                createdAt = System.currentTimeMillis() / 1000,
                model = request.model,
                output = listOf(
                    ResponseOutputMessage(
                        id = "msg_proxy_${UUID.randomUUID()}",
                        content = listOf(ResponseOutputText(text = answer)),
                    ),
                ),
            ),
        )
    } catch (e: CliTimeoutException) {
        call.respondOpenAiError(HttpStatusCode.GatewayTimeout, "api_error", e.message ?: "таймаут CLI")
    } catch (e: CliFailedException) {
        call.respondOpenAiError(HttpStatusCode.InternalServerError, "api_error", e.message ?: "ошибка CLI")
    }
}

private suspend fun ApplicationCall.respondOpenAiError(status: HttpStatusCode, type: String, message: String) {
    respond(status, OpenAiErrorResponse(error = OpenAiErrorBody(message = message, type = type)))
}

private fun Long.asSeconds(): String = "%.1fs".format(this / 1000.0)
