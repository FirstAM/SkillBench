package skillbench.proxy.api

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import java.io.IOException
import skillbench.proxy.api.anthropic.anthropicRoutes
import skillbench.proxy.api.openai.openAiRoutes
import skillbench.proxy.application.UsageDashboard
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.AvailableModel
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ModelCatalog
import skillbench.proxy.proxyHttp

internal typealias Complete = suspend (CompletionRequest) -> CompletionResult

internal fun Application.codexModule(
    contract: ApiContract,
    catalog: ModelCatalog = ModelCatalog { emptyList() },
    usage: UsageDashboard? = null,
    separateAttachments: Boolean = true,
    complete: Complete,
) {
    val debug = System.getenv("CODEX_PROXY_DEBUG").toBoolean()
    environment.log.info("[proxy] API=${contract.name.lowercase()}")
    if (debug) {
        environment.log.warn("[proxy] DEBUG logs include full instructions, conversation history and responses. These may contain secrets.")
    } else {
        environment.log.info("[proxy] Logs include up to $LOG_PREVIEW_LIMIT characters of user and assistant text.")
    }
    proxyHttp(wireJson) {
        usage?.let { usageRoutes(it) }
        when (contract) {
            ApiContract.ANTHROPIC -> anthropicRoutes(complete, catalog, debug, separateAttachments)
            ApiContract.OPENAI -> openAiRoutes(complete, catalog, debug, separateAttachments)
        }
    }
}

internal class RequestHandler(
    val complete: Complete,
    val catalog: ModelCatalog,
    val debug: Boolean,
    val separateAttachments: Boolean,
    val respondError: suspend ApplicationCall.(HttpStatusCode, ErrorDetails) -> Unit,
) {
    val recent = RecentContexts()

    suspend inline fun <reified Request : ProviderRequest, reified Body : Any> handle(
        call: ApplicationCall,
        stream: StreamProtocol,
        crossinline reply: (Request, CompletionResult) -> Reply<Body>,
    ) {
        val logger = call.application.environment.log
        val log = RequestLog(call.request.path(), debug, logger::info, logger::warn)
        val body: Request
        val request = try {
            body = call.receive<Request>()
            val sessionId = call.sessionId()
            if (separateAttachments) body.prepareForAppServer(sessionId) else body.prepare(sessionId)
        } catch (_: BadRequestException) {
            invalidRequest(call, log, "Invalid JSON request")
            return
        } catch (e: IllegalArgumentException) {
            invalidRequest(call, log, e.message ?: "Invalid request")
            return
        }
        val completion = log.received(request, recent)
        if (request.stream) {
            call.respondEventStream(stream) {
                runBackend(log, { _, error -> sequenceOf(stream.error(error)) }) {
                    val result = complete(completion)
                    val response = reply(body, result)
                    sequence {
                        yieldAll(response.events())
                        log.completed(result) { wireJson.encodeToString(response.body) }
                    }
                }
            }
            return
        }
        val answer = runHttp(call, log) { complete(completion) }
            ?: return
        val response = reply(body, answer)
        call.respond(response.body)
        log.completed(answer) { wireJson.encodeToString(response.body) }
    }

    suspend fun models(call: ApplicationCall): List<AvailableModel>? {
        return runHttp(call, null) { catalog.listModels() }
    }

    suspend fun <T> runHttp(call: ApplicationCall, log: RequestLog?, operation: suspend () -> T): T? {
        return runBackend<T?>(log, { status, error ->
            call.respondError(status, error)
            null
        }, operation)
    }

    suspend fun <T> runBackend(
        log: RequestLog?,
        onError: suspend (HttpStatusCode, ErrorDetails) -> T,
        operation: suspend () -> T,
    ): T {
        return try {
            operation()
        } catch (e: CodexFailure) {
            val status = when {
                e.timeout -> HttpStatusCode.GatewayTimeout
                e.inputTooLarge -> HttpStatusCode.PayloadTooLarge
                else -> HttpStatusCode.BadGateway
            }
            val message = e.message ?: "Codex error"
            log?.failed(status, message, e.exitCode)
            val type = if (e.inputTooLarge) "request_too_large" else "api_error"
            onError(status, ErrorDetails(type, message))
        } catch (_: IOException) {
            val message = "Cannot run Codex. Check CODEX_BIN and CLI login."
            log?.failed(HttpStatusCode.BadGateway, message)
            onError(HttpStatusCode.BadGateway, ErrorDetails("api_error", message))
        }
    }

    suspend fun invalidRequest(call: ApplicationCall, log: RequestLog, message: String) {
        log.invalid(call.sessionId())
        call.respondError(HttpStatusCode.BadRequest, ErrorDetails("invalid_request_error", message))
    }
}

// Don't infer identity from generic user IDs, addresses, or request IDs.
private fun ApplicationCall.sessionId(): String? {
    val headers = listOf("X-Claude-Code-Session-Id", "X-OpenCode-Session-Id", "session_id")
    val matches = headers.flatMap { name ->
        request.headers.getAll(name).orEmpty().map { name to it.trim() }
    }
    val (name, value) = matches.singleOrNull()
        ?: return null
    if (value.isBlank() || value.length > 256 || ',' in value) {
        return null
    }
    return "$name:$value"
}
