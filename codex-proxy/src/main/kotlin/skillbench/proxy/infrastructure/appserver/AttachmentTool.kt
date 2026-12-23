package skillbench.proxy.infrastructure.appserver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import skillbench.proxy.application.AttachmentReader
import skillbench.proxy.application.ThreadManager

internal object AttachmentTool {
    private const val NAME = "proxy_read_attachment"
    private val json = Json { ignoreUnknownKeys = true }

    val spec = buildJsonObject {
        put("type", "function")
        put("name", NAME)
        put("description", "Read a supplied attachment by id. Start at offset 0, then use next. " +
            "Optional literal search jumps to a match. Returns up to 8192 UTF-16 units. " +
            "For PDF, page starts at 1. Offset and search apply to that page. EOF ends only that page. " +
            "Scans return an image. Set asImage=true for diagrams or layout. Read only relevant pages.")
        putJsonObject("inputSchema") {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("id") { put("type", "string") }
                putJsonObject("offset") { put("type", "integer") }
                putJsonObject("search") { put("type", "string") }
                putJsonObject("page") {
                    put("type", "integer")
                    put("minimum", 1)
                }
                putJsonObject("asImage") { put("type", "boolean") }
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
    private data class Args(
        val id: String,
        val offset: Int = 0,
        val search: String? = null,
        val page: Int = 1,
        val asImage: Boolean = false,
    )

    private fun read(reader: AttachmentReader, args: Args): AttachmentResult? {
        val pdf = reader.pdf(args.id)
        if (pdf != null) {
            return PdfPageReader.read(pdf, args.page, args.offset, args.search, args.asImage)
        }
        return reader.read(args.id, args.offset, args.search)?.let { AttachmentResult(it) }
    }

    fun reply(id: JsonPrimitive, params: JsonObject?, threads: ThreadManager): String {
        val call = try {
            params?.let { json.decodeFromJsonElement<Call>(it) }
        } catch (_: IllegalArgumentException) {
            null
        }
        if (call == null || call.tool != NAME) {
            return AppServerProtocol.reject(id)
        }
        val reader = threads.attachmentReader(call.threadId, call.turnId)
        val content = reader?.let { read(it, call.arguments) }
        return buildJsonObject {
            put("id", id)
            putJsonObject("result") {
                put("success", content?.success == true)
                putJsonArray("contentItems") {
                    addJsonObject {
                        put("type", "inputText")
                        put("text", content?.text ?: "Unknown attachment or invalid range for this turn")
                    }
                    content?.imageUrl?.let { url ->
                        addJsonObject {
                            put("type", "inputImage")
                            put("imageUrl", url)
                        }
                    }
                }
            }
        }.toString()
    }
}
