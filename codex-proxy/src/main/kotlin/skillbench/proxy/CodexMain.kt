package skillbench.proxy

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import java.io.IOException

fun main(args: Array<String>) {
    val host = System.getenv("CODEX_PROXY_HOST") ?: "0.0.0.0"
    startProxy(args, "CODEX_PROXY_PORT", 8091, host) { contract ->
        val binary = resolveCodexBinary()
        environment.log.info("[proxy] Codex CLI: $binary")
        codexModule(contract, CodexCliRunner(binary)::complete)
    }
}

fun Application.codexModule(contract: Contract = Contract.BOTH, complete: suspend (Turn) -> Answer) {
    val slots = Semaphore(4)
    val debug = System.getenv("CODEX_PROXY_DEBUG").toBoolean()
    val logger = environment.log
    if (debug) {
        logger.warn("[proxy] DEBUG enabled. Logs include prompts, responses and tool arguments.")
    }
    proxyRoutes(contract, piAlias = true) { call, endpoint ->
        val log = RequestLog(call.request.path(), debug, logger::info, logger::warn)
        val turn = try {
            Turn(endpoint, call.receive<JsonObject>())
        } catch (_: io.ktor.server.plugins.BadRequestException) {
            call.failure(endpoint, log, HttpStatusCode.BadRequest, "Invalid JSON request")
            return@proxyRoutes
        } catch (e: IllegalArgumentException) {
            call.failure(endpoint, log, HttpStatusCode.BadRequest, e.message ?: "Invalid request")
            return@proxyRoutes
        }
        log.received(turn)
        val answer = try {
            slots.withPermit { complete(turn) }
        } catch (e: CodexFailure) {
            val status = if (e.timeout) HttpStatusCode.GatewayTimeout else HttpStatusCode.BadGateway
            call.failure(endpoint, log, status, e.message ?: "Codex error", e.exitCode)
            return@proxyRoutes
        } catch (_: IOException) {
            call.failure(endpoint, log, HttpStatusCode.BadGateway, "Cannot run Codex. Check CODEX_BIN and CLI login.")
            return@proxyRoutes
        }
        val reply = when (endpoint) {
            Endpoint.MESSAGES -> Messages(turn.model, answer)
            Endpoint.CHAT -> Chat(turn.model, answer)
            Endpoint.RESPONSES -> Responses(turn.model, answer)
        }
        if (turn.stream) {
            call.respondTextWriter(ContentType.Text.EventStream) {
                for (event in reply.events()) {
                    if (endpoint != Endpoint.CHAT) {
                        write("event: ${event.string("type")}\n")
                    }
                    write("data: $event\n\n")
                    flush()
                }
                if (endpoint == Endpoint.CHAT) {
                    write("data: [DONE]\n\n")
                }
            }
        } else {
            call.respond(reply.body)
        }
        log.completed(answer, reply.body)
    }
}

private suspend fun ApplicationCall.failure(
    endpoint: Endpoint,
    log: RequestLog,
    status: HttpStatusCode,
    message: String,
    exitCode: Int? = null,
) {
    log.failed(status, if (status == HttpStatusCode.BadRequest) "Invalid request" else message, exitCode)
    val type = if (status == HttpStatusCode.BadRequest) "invalid_request_error" else "api_error"
    val error = obj("type" to type, "message" to message)
    respond(status, if (endpoint == Endpoint.MESSAGES) obj("type" to "error", "error" to error) else obj("error" to error))
}
