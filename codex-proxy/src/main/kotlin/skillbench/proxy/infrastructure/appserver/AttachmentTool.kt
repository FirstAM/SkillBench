package skillbench.proxy.infrastructure.appserver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import skillbench.proxy.application.ThreadManager

internal object AttachmentTool {
    private const val NAME = "proxy_read_attachment"
    private val json = Json { ignoreUnknownKeys = true }

    val spec = buildJsonObject {
        put("type", "function")
        put("name", NAME)
        put("description", "Read a supplied attachment by id. Start at offset 0, then use next. " +
            "Optional literal search jumps to a match. Returns up to 8192 UTF-16 units. Do not read unrelated chunks.")
        putJsonObject("inputSchema") {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("id") { put("type", "string") }
                putJsonObject("offset") { put("type", "integer") }
                putJsonObject("search") { put("type", "string") }
            }
            putJsonArray("required") {
                add("id")
                add("offset")
            }
            put("additionalProperties", false)
        }
    }

    @Serializable
    private data class Call(val threadId: String, val turnId: String, val tool: String, val arguments: Args)

    @Serializable
    private data class Args(val id: String, val offset: Int = 0, val search: String? = null)

    fun reply(id: JsonPrimitive, params: JsonObject?, threads: ThreadManager): String {
        val call = try {
            params?.let { json.decodeFromJsonElement<Call>(it) }
        } catch (_: IllegalArgumentException) {
            null
        }
        if (call == null || call.tool != NAME) {
            return AppServerProtocol.reject(id)
        }
        val args = call.arguments
        val content = threads.readAttachment(call.threadId, call.turnId, args.id, args.offset, args.search)
        return buildJsonObject {
            put("id", id)
            putJsonObject("result") {
                put("success", content != null)
                putJsonArray("contentItems") {
                    addJsonObject {
                        put("type", "inputText")
                        put("text", content ?: "Unknown attachment or invalid range for this turn")
                    }
                }
            }
        }.toString()
    }
}
