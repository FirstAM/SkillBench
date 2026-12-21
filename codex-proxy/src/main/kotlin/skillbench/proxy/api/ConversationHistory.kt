package skillbench.proxy.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.Conversation
import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.SessionContext
import java.security.MessageDigest
import java.util.HexFormat

internal class ConversationHistory<T>(
    sessionId: String,
    protocol: String,
    model: String,
    instructions: Instructions,
    private val messages: List<T>,
    private val userText: (T) -> String?,
    private val canonical: (T) -> String,
    private val assistant: (CompletionResult) -> List<T>,
    private val toolResults: (T) -> List<String>,
    private val encodeDelta: (List<T>, List<String>) -> String,
) : Conversation {
    override val messageCount = messages.size
    override val threadName: String?
        get() = messages.asReversed().firstNotNullOfOrNull(userText)?.let(::threadTitle)

    private val source = when (sessionId.substringBefore(':')) {
        "X-Claude-Code-Session-Id" -> "Claude Code"
        "X-OpenCode-Session-Id" -> "OpenCode"
        "session_id" -> "Pi"
        else -> null
    }
    override val context = SessionContext(
        sessionKey = fingerprintOf(sessionId),
        key = fingerprintOf(sessionId, protocol, model, instructions.text),
        model = model,
        toolCount = instructions.toolCount,
        protocol = protocol,
        harness = source,
        systemHash = fingerprintOf(instructions.system),
        toolsHash = fingerprintOf(instructions.encodeTools()),
    )

    // Request-local state only. Reuse the digest of the checked prefix when saving the next window.
    private data class Prefix(val size: Int, val digest: MessageDigest)
    private var checkedPrefix: Prefix? = null

    override fun checkpoint(result: CompletionResult): HistoryCheckpoint {
        val reply = assistant(result)
        val prefix = checkedPrefix
        checkedPrefix = null
        val digest = prefix?.digest ?: newDigest()
        for (index in (prefix?.size ?: 0) until messages.size) {
            digest.append(canonical(messages[index]))
        }
        reply.forEach { digest.append(canonical(it)) }
        return HistoryCheckpoint(
            size = messages.size + reply.size,
            fingerprint = digest.finish(),
            callIds = result.calls.map { it.id },
        )
    }

    override fun continuation(previous: HistoryCheckpoint): String? {
        if (messages.size <= previous.size) {
            return null
        }
        val digest = newDigest()
        for (index in 0 until previous.size) {
            digest.append(canonical(messages[index]))
        }
        // Some JVM providers cannot snapshot a digest. In that case checkpoint() reads the prefix again.
        checkedPrefix = try {
            Prefix(previous.size, digest.clone() as MessageDigest)
        } catch (_: CloneNotSupportedException) {
            null
        }
        if (digest.finish() != previous.fingerprint) {
            return null
        }
        val newMessages = messages.subList(previous.size, messages.size)
        val results = newMessages.flatMap(toolResults)
        if (results.size != previous.callIds.size || results.toSet() != previous.callIds.toSet()) {
            return null
        }
        // Codex emits calls without IDs. The proxy assigns them before replying to the harness.
        return encodeDelta(newMessages, previous.callIds)
    }
}

internal fun fingerprintOf(vararg parts: String): String {
    val digest = newDigest()
    parts.forEach { digest.append(it) }
    return digest.finish()
}

private fun newDigest() = MessageDigest.getInstance("SHA-256")

private fun MessageDigest.append(value: String) {
    val bytes = value.toByteArray()
    update(bytes.size.toString().toByteArray())
    update(':'.code.toByte())
    update(bytes)
}

private fun MessageDigest.finish() = HexFormat.of().formatHex(digest())

// OpenAI clients can reformat the JSON argument string when replaying a call.
internal fun canonicalArguments(arguments: String): String {
    return try {
        Json.parseToJsonElement(arguments).jsonObject.toString()
    } catch (_: IllegalArgumentException) {
        arguments
    }
}
