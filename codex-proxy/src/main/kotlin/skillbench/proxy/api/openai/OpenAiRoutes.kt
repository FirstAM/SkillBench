package skillbench.proxy.api.openai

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
private data class OpenAiError(val error: ErrorDetails)

@Serializable
private data class ResponseStreamError(
    val type: String,
    val code: String,
    val message: String,
    val param: String?,
    @SerialName("sequence_number") val sequenceNumber: Int,
)

private val chatStream = StreamProtocol { event(OpenAiError(it)) }
private val responsesStream = StreamProtocol {
    event(ResponseStreamError("error", it.type, it.message, null, 0), "error")
}

internal fun Route.openAiRoutes(complete: Complete, catalog: ModelCatalog, debug: Boolean, separateAttachments: Boolean) {
    val handler = RequestHandler(complete, catalog, debug, separateAttachments) { status, error ->
        respond(status, OpenAiError(error))
    }
    for (path in listOf("/v1/models", "/models")) {
        get(path) {
            val models = handler.models(call)
                ?: return@get
            val data = models.map { OpenAiModel(it.id, "model", created = 0, ownedBy = "openai") }
            call.respond(OpenAiModelList("list", data))
        }
    }
    post("/v1/chat/completions") {
        handler.handle<ChatRequest, ChatCompletion>(call, chatStream) { request, answer ->
            ChatReply(request.model, answer, request.streamOptions?.includeUsage == true)
        }
    }
    // Pi sends /responses when its provider URL has no /v1 suffix.
    for (path in listOf("/v1/responses", "/responses")) {
        post(path) {
            handler.handle<ResponsesRequest, OpenAiResponse>(call, responsesStream) { request, answer ->
                ResponsesReply(request.model, answer)
            }
        }
    }
}

@Serializable
private data class OpenAiModelList(
    @SerialName("object") val kind: String,
    val data: List<OpenAiModel>,
)

@Serializable
private data class OpenAiModel(
    val id: String,
    @SerialName("object") val kind: String,
    val created: Long,
    @SerialName("owned_by") val ownedBy: String,
)
