package skillbench.proxy.api

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonPrimitive
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.SessionContext
import skillbench.proxy.domain.ThreadReason
import skillbench.proxy.domain.TurnObserver
import kotlin.time.TimeSource

internal const val LOG_PREVIEW_LIMIT = 48

// Compare adjacent requests only for diagnostics. Never use this map to select a thread.
internal class RecentContexts {
    private data class Entry(val requestId: String, val context: SessionContext)
    private val bySession = LinkedHashMap<String, Entry>(32, 0.75f, true)

    @Synchronized
    fun changes(requestId: String, context: SessionContext?): String? {
        if (context == null) {
            return null
        }
        val prior = bySession.put(context.sessionKey, Entry(requestId, context))
        if (bySession.size > 32) {
            bySession.remove(bySession.keys.first())
        }
        if (prior == null || prior.context.key == context.key) {
            return null
        }
        val previous = prior.context
        val changes = buildList {
            if (previous.model != context.model) add("model")
            if (previous.protocol != context.protocol) add("API")
            if (previous.systemHash != context.systemHash) add("system")
            if (previous.toolCount != context.toolCount) {
                add("tools:${previous.toolCount}→${context.toolCount}")
            } else if (previous.toolsHash != context.toolsHash) {
                add("tool-definitions")
            }
            if (isEmpty()) add("settings")
        }
        return "since=${prior.requestId} changed=${changes.joinToString(",")}"
    }
}

internal class RequestLog(
    path: String,
    private val debug: Boolean,
    private val info: (String) -> Unit,
    private val warn: (String) -> Unit,
) : TurnObserver {
    private val started = TimeSource.Monotonic.markNow()
    private val requestId = id("").take(8)
    private val route = "POST ${label(path)}"
    private var context = "none"
    private var session = "none"
    private var thread = "unassigned"
    private var source = ""
    private var details = ""
    private var received = 0
    private var promptPreview = ""
    private var debugRequest: CompletionRequest? = null
    private var logged = false

    private fun header(event: String, decision: String? = null): String = buildString {
        append("$event session=$session thread=$thread")
        if (decision != null) append(" $decision")
        append(" context=$context")
    }

    fun received(request: ApiRequest, recent: RecentContexts): CompletionRequest {
        val turn = request.completion
        val current = turn.conversation?.context
        context = current?.contextId ?: "none"
        session = current?.sessionId ?: "none"
        received = request.messageCount
        promptPreview = request.promptPreview
        debugRequest = turn.takeIf { debug }
        val changes = recent.changes(requestId, current)
        source = "${current?.harness ?: route} ${label(turn.model)}"
        details = buildString {
            append("tools=${request.toolCount}")
            if (changes != null) {
                append(" | $changes")
            }
            if (debug) {
                if (current?.harness != null) append(" | route=$route")
                append(" stream=${request.stream}")
            }
        }
        return turn.copy(observer = this)
    }

    override fun selected(threadId: String?, reason: ThreadReason, skipped: Int, prompt: String) {
        thread = threadId?.let(::displayId) ?: "unavailable"
        val decision = when (reason) {
            ThreadReason.NEW_CONTEXT,
            ThreadReason.HISTORY_CHANGED,
            ThreadReason.RESUME_FAILED,
            ThreadReason.EXEC -> "NEW (создан новый тред)"
            ThreadReason.CONTINUATION -> "REUSED"
            ThreadReason.RESTORED -> "RESTORED"
            ThreadReason.NO_SESSION -> "ISOLATED (сессия не определена)"
            ThreadReason.BUSY -> "ISOLATED (контекст занят)"
        }
        logged = true
        info(buildString {
            appendLine(header("→ REQUEST", decision))
            append("  $source | $details")
            append(" | messages[received=$received skipped=$skipped sent=${received - skipped}]")
            appendLine(" | request_id=$requestId")
            append("  Prompt: ${snippet(promptPreview)}")
            debugRequest?.let { full ->
                append("\n  DEBUG inputChars=${prompt.length}")
                append(" instructions=${JsonPrimitive(full.developerInstructions).toString().singleLine()}")
                append(" history=${full.prompt.singleLine()}")
                if (skipped > 0) {
                    append(" sent=${prompt.singleLine()}")
                }
            }
        })
    }

    override fun compacted(turnId: String) {
        info("${header("◆ COMPACTION")} turn=${displayId(turnId)} | request_id=$requestId")
    }

    fun completed(answer: CompletionResult, responseBody: () -> String) {
        info(buildString {
            append("${header("← RESPONSE")} | 200 OK | ${duration()}")
            answer.usage?.let {
                append(" | tokens=${it.totalTokens} (in=${it.inputTokens} out=${it.outputTokens}")
                if (it.cachedInputTokens > 0) append(" cached=${it.cachedInputTokens}")
                if (it.reasoningOutputTokens > 0) append(" reasoning_tokens=${it.reasoningOutputTokens}")
                append(")")
            }
            if (answer.calls.isNotEmpty()) {
                append(" | calls=${answer.calls.joinToString(",", limit = 3) { snippet(it.name) }}")
            }
            val text = snippet(answer.text)
            if (text.isNotEmpty() || answer.calls.isEmpty()) {
                append(" | text=${text.ifEmpty { "[no text]" }}")
            }
            if (debug) {
                append(" | DEBUG response=${responseBody().singleLine()}")
            }
            append(" | request_id=$requestId")
        })
    }

    fun invalid(sessionId: String?) {
        session = sessionId?.let { fingerprintOf(it).take(12) } ?: "none"
        failed(HttpStatusCode.BadRequest, "Invalid request")
    }

    fun failed(status: HttpStatusCode, reason: String, exitCode: Int? = null) {
        val event = if (status == HttpStatusCode.GatewayTimeout) "TIMEOUT" else "ERROR"
        val exit = exitCode?.let { " exit_code=$it" }.orEmpty()
        val request = if (logged || details.isEmpty()) route else "$source | $details"
        warn("${header("← $event")} | $status | ${duration()} | $request$exit | reason=${label(reason)} | request_id=$requestId")
    }

    private fun duration() = "${started.elapsedNow().inWholeMilliseconds}ms"
    private fun snippet(value: String) = preview(sequenceOf(value), LOG_PREVIEW_LIMIT)
    private fun label(value: String) = value.take(160).replace(controlCharacters, "?")

    private fun displayId(id: String): String {
        if (!debug && uuid.matches(id)) {
            return id.takeLast(8)
        }
        return label(id)
    }

    private fun String.singleLine(): String {
        return replace(controlCharacters) { "\\u" + it.value.single().code.toString(16).padStart(4, '0') }
    }

    private companion object {
        val uuid = Regex("""[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}""")
        val controlCharacters = Regex("""[\p{Cc}\p{Zl}\p{Zp}]""")
    }
}
