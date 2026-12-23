package skillbench.proxy.api.anthropic

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import skillbench.proxy.api.Complete
import skillbench.proxy.api.ErrorDetails
import skillbench.proxy.api.RequestHandler
import skillbench.proxy.api.StreamProtocol
import skillbench.proxy.api.event
import skillbench.proxy.domain.ModelCatalog

@Serializable
private data class AnthropicError(val type: String, val error: ErrorDetails)

private val messageStream = StreamProtocol(ping = event(mapOf("type" to "ping"), "ping")) {
    event(AnthropicError("error", it), "error")
}

internal fun Route.anthropicRoutes(complete: Complete, catalog: ModelCatalog, debug: Boolean, separateAttachments: Boolean) {
    val handler = RequestHandler(complete, catalog, debug, separateAttachments) { status, error ->
        respond(status, AnthropicError("error", error))
    }
    get("/v1/models") {
        val models = handler.models(call)
            ?: return@get
        val data = models.map { AnthropicModel(it.id, "model", it.displayName, "1970-01-01T00:00:00Z") }
        call.respond(AnthropicModelList(data, data.firstOrNull()?.id, data.lastOrNull()?.id, hasMore = false))
    }
    post("/v1/messages") {
        handler.handle<AnthropicRequest, AnthropicResponse>(call, messageStream) { request, answer ->
            MessagesReply(request.model, answer)
        }
    }
}

@Serializable
private data class AnthropicModelList(
    val data: List<AnthropicModel>,
    @SerialName("first_id") val firstId: String?,
    @SerialName("last_id") val lastId: String?,
    @SerialName("has_more") val hasMore: Boolean,
)

@Serializable
private data class AnthropicModel(
    val id: String,
    val type: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("created_at") val createdAt: String,
)
