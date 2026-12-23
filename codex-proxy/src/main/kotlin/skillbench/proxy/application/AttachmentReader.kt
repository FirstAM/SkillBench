package skillbench.proxy.application

internal class AttachmentReader(
    private val files: Map<String, String>,
    private val pdfs: Map<String, ByteArray> = emptyMap(),
) {
    fun pdf(id: String): ByteArray? = pdfs[id]

    fun read(id: String, offset: Int, search: String?): String? {
        val content = files[id]
            ?: return null
        return readChunk(content, offset, search)
    }
}

// Offsets are UTF-16 indices, so a client can resume at the returned next offset without rescanning.
internal fun readChunk(content: String, offset: Int, search: String?): String? {
    if (offset !in 0..content.length || (search?.length ?: 0) > 128) {
        return null
    }
    var start = if (search.isNullOrEmpty()) offset else content.indexOf(search, offset)
    if (start < 0) {
        return "No match from offset=$offset"
    }
    if (start in 1 until content.length && content[start].isLowSurrogate()) {
        start--
    }
    var end = start + minOf(content.length - start, 8192)
    if (end < content.length && content[end].isLowSurrogate()) {
        end--
    }
    val next = if (end == content.length) "EOF" else end.toString()
    return "offset=$start next=$next length=${content.length}\n${content.substring(start, end)}"
}
