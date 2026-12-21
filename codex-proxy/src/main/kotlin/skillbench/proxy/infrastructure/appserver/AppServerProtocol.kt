package skillbench.proxy.infrastructure.appserver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.ThreadConfig
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.WeeklyLimit
import skillbench.proxy.infrastructure.StructuredOutput

internal object AppServerProtocol {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Serializable
    data class Message(
        val id: JsonPrimitive? = null,
        val method: String? = null,
        val params: JsonObject? = null,
        val result: JsonObject? = null,
        val error: Error? = null,
    )

    @Serializable
    data class Error(val code: Int, val message: String = "")

    @Serializable
    data class Result(
        val thread: Resource? = null,
        val turn: Resource? = null,
        val data: List<TurnSummary>? = null,
    )

    @Serializable
    data class UsageNotification(val threadId: String, val turnId: String, val tokenUsage: Usage)

    @Serializable
    data class Usage(val total: TokenUsage, val last: TokenUsage)

    fun usage(params: JsonObject): UsageNotification? {
        return try {
            json.decodeFromJsonElement<UsageNotification>(params)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @Serializable
    private data class Limits(
        val rateLimits: Bucket? = null,
        val rateLimitsByLimitId: Map<String, Bucket?>? = null,
    )

    @Serializable
    private data class Bucket(
        val limitId: String? = null,
        val primary: Window? = null,
        val secondary: Window? = null,
    )

    @Serializable
    private data class Window(
        val usedPercent: Int,
        val windowDurationMins: Int? = null,
        val resetsAt: Long? = null,
    )

    fun weeklyLimit(result: JsonObject): WeeklyLimit? {
        val limits = json.decodeFromJsonElement<Limits>(result)
        val bucket = limits.rateLimitsByLimitId?.get("codex")
            ?: limits.rateLimits?.takeIf { it.limitId == null || it.limitId == "codex" }
            ?: return null
        val week = listOfNotNull(bucket.primary, bucket.secondary).firstOrNull {
            it.windowDurationMins == 7 * 24 * 60 && it.usedPercent in 0..100 && it.resetsAt != null
        } ?: return null
        return WeeklyLimit(week.usedPercent, requireNotNull(week.resetsAt))
    }

    @Serializable
    data class ModelPage(val data: List<Model>, val nextCursor: String? = null)

    @Serializable
    data class Model(val id: String, val displayName: String? = null, val hidden: Boolean = false)

    @Serializable
    private data class ModelList(val cursor: String?, val includeHidden: Boolean = false, val limit: Int = 100)

    fun modelList(cursor: String?) = json.encodeToJsonElement(ModelList(cursor)).jsonObject

    fun modelPage(result: JsonObject) = json.decodeFromJsonElement<ModelPage>(result)

    fun result(payload: JsonObject) = json.decodeFromJsonElement<Result>(payload)

    @Serializable
    data class TurnSummary(val id: String, val status: String)

    @Serializable
    data class CompletedTurn(val id: String, val status: String, val error: TurnError? = null) {
        fun failure(): CodexFailure? {
            if (status == "completed") {
                return null
            }
            if (status == "interrupted") {
                return CodexFailure("Codex turn interrupted")
            }
            // The upstream message may include an entire response body or a URL with credentials.
            val info = error?.codexErrorInfo
            val connection = (info as? JsonObject)?.get("httpConnectionFailed") as? JsonObject
            val code = (connection?.get("httpStatusCode") as? JsonPrimitive)?.intOrNull
            val reason = when {
                code == 401 || info == JsonPrimitive("unauthorized") ->
                    "Codex 401 Unauthorized. Run codex login with the CODEX_HOME shown at proxy startup."
                code != null && code in 400..599 -> "Codex upstream HTTP $code"
                else -> "Codex turn failed"
            }
            return CodexFailure(reason)
        }
    }

    @Serializable
    data class TurnError(val codexErrorInfo: JsonElement? = null)

    fun completedTurn(params: JsonObject): CompletedTurn? {
        val turn = params["turn"] as? JsonObject
            ?: return null
        return json.decodeFromJsonElement<CompletedTurn>(turn)
    }

    @Serializable
    data class Resource(val id: String)

    @Serializable
    private data class ThreadStart(
        val model: String,
        val developerInstructions: String?,
        val ephemeral: Boolean,
        val sandbox: String = "read-only",
        val approvalPolicy: String = "never",
    )

    @Serializable
    private data class ThreadSetName(val threadId: String, val name: String)

    fun threadName(threadId: String, name: String) = json.encodeToJsonElement(ThreadSetName(threadId, name)).jsonObject

    @Serializable
    private data class LatestTurn(
        val threadId: String,
        val limit: Int = 1,
        val sortDirection: String = "desc",
        val itemsView: String = "notLoaded",
    )

    @Serializable
    private data class ThreadResume(
        val threadId: String,
        val model: String,
        val developerInstructions: String?,
        val cwd: String,
        val excludeTurns: Boolean = true,
        val sandbox: String = "read-only",
        val approvalPolicy: String = "never",
    )

    @Serializable
    private data class TextInput(val text: String, val type: String = "text")

    @Serializable
    private data class TurnStart(
        val threadId: String,
        val input: List<TextInput>,
        val outputSchema: JsonObject,
        val effort: String?,
    )

    val initialize = buildJsonObject {
        putJsonObject("clientInfo") {
            put("name", "skillbench")
            put("version", "1")
        }
    }

    fun threadStart(config: ThreadConfig, persistent: Boolean): JsonObject {
        val params = ThreadStart(config.model, config.developerInstructions, ephemeral = !persistent)
        return json.encodeToJsonElement(params).jsonObject
    }

    fun latestTurn(threadId: String) = json.encodeToJsonElement(LatestTurn(threadId)).jsonObject

    fun threadResume(threadId: String, config: ThreadConfig, cwd: String): JsonObject {
        val params = ThreadResume(threadId, config.model, config.developerInstructions, cwd)
        return json.encodeToJsonElement(params).jsonObject
    }

    fun turnStart(threadId: String, request: CompletionRequest, effort: String?): JsonObject {
        val params = TurnStart(threadId, listOf(TextInput(request.prompt)), StructuredOutput.schema(request), effort)
        return json.encodeToJsonElement(params).jsonObject
    }

    fun decode(line: String) = json.decodeFromString<Message>(line)

    fun encode(method: String, params: JsonObject, id: Long? = null): String {
        return json.encodeToString(Message(id = id?.let { JsonPrimitive(it) }, method = method, params = params))
    }

    fun reject(id: JsonPrimitive): String {
        val error = Error(-32601, "Unsupported server request")
        return json.encodeToString(Message(id = id, error = error))
    }
}
