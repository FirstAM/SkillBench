package skillbench.proxy

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

// Which contracts the proxy serves. Selected by a launch argument: anthropic | openai | both.
enum class Contract {
    ANTHROPIC, OPENAI, BOTH;

    val servesAnthropic: Boolean get() = this != OPENAI
    val servesOpenAi: Boolean get() = this != ANTHROPIC
}

enum class Endpoint { MESSAGES, CHAT, RESPONSES }

fun startProxy(args: Array<String>, portVariable: String, defaultPort: Int, host: String, module: Application.(Contract) -> Unit) {
    val contract = args.firstNotNullOfOrNull { arg -> Contract.entries.firstOrNull { it.name.equals(arg, ignoreCase = true) } }
        ?: Contract.BOTH
    val port = args.firstNotNullOfOrNull { it.toIntOrNull() }
        ?: System.getenv(portVariable)?.toIntOrNull()
        ?: defaultPort

    embeddedServer(CIO, host = host, port = port) { module(contract) }
        .start(wait = true)
}

fun Application.proxyRoutes(
    contract: Contract,
    piAlias: Boolean = false,
    handle: suspend (ApplicationCall, Endpoint) -> Unit,
) {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    environment.log.info("[proxy] contracts: ${if (contract == Contract.BOTH) "anthropic + openai" else contract.name.lowercase()}")

    routing {
        get("/health") {
            call.respondText("ok")
        }

        if (contract.servesAnthropic) {
            post("/v1/messages") { handle(call, Endpoint.MESSAGES) }
        }
        if (contract.servesOpenAi) {
            post("/v1/chat/completions") { handle(call, Endpoint.CHAT) }
            post("/v1/responses") { handle(call, Endpoint.RESPONSES) }
            if (piAlias) {
                post("/responses") { handle(call, Endpoint.RESPONSES) }
            }
        }
    }
}
