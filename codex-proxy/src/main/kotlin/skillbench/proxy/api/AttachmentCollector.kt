package skillbench.proxy.api

import skillbench.proxy.domain.Attachments
import skillbench.proxy.domain.ImageInput
import java.util.Base64

// Replace payloads before serializing history. Stable references also participate in prefix matching.
internal class AttachmentCollector {
    private val images = mutableListOf<ImageInput>()
    private val files = mutableMapOf<String, String>()
    private val pdfs = mutableMapOf<String, ByteArray>()
    private var inlineToolChars = 0L

    fun collected() = Attachments(images, files, pdfs)

    fun text(index: Int, value: String, tool: Boolean): String {
        if (value.startsWith("data:image/") && value.indexOf(";base64,") in 11..120) {
            return image(index, value)
        }
        if (value.startsWith("data:") && value.indexOf(";base64,") in 5..120) {
            return file(index, value)
        }
        if (value.length > INLINE_LIMIT) {
            return store(value, "text")
        }
        if (tool && value.length >= 1024) {
            if (inlineToolChars + value.length > INLINE_LIMIT) {
                return store(value, "text")
            }
            inlineToolChars += value.length
        }
        return value
    }

    fun image(index: Int, url: String): String {
        require(url.startsWith("data:image/") && url.indexOf(";base64,") in 11..120 || url.startsWith("https://")) {
            "Expected an inline image or HTTPS image URL"
        }
        images.add(ImageInput(index, url))
        return "[image ${images.size} id=${fingerprintOf(url).take(24)}]"
    }

    fun file(index: Int, data: String, name: String? = null, mediaType: String? = null): String {
        if (data.startsWith("data:image/")) {
            return image(index, data)
        }
        if (mediaType?.startsWith("image/") == true) {
            return image(index, "data:$mediaType;base64,$data")
        }
        val encoded = if (data.startsWith("data:")) {
            require(data.indexOf(";base64,") in 5..120) { "Expected base64 file data" }
            data.substringAfter(";base64,")
        } else {
            data
        }
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid base64 attachment")
        }
        val type = mediaType ?: data.takeIf { it.startsWith("data:") }?.substringBefore(';')?.removePrefix("data:")
        val pdf = bytes.size >= 5 && bytes.decodeToString(0, 5) == "%PDF-"
        if (pdf || type.equals("application/pdf", true) || name?.endsWith(".pdf", true) == true) {
            require(pdf) { "Invalid PDF header" }
            val id = fingerprintOf("pdf", encoded).take(24)
            pdfs[id] = bytes
            return marker(id, "pdf", "page=1", name, "application/pdf")
        }
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true).takeUnless { '\u0000' in it }
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
        val format = if (text == null) "base64" else "text"
        return store(text ?: encoded, format, name, type)
    }

    fun store(value: String, format: String, name: String? = null, mediaType: String? = null): String {
        val id = fingerprintOf(format, value).take(24)
        files[id] = value
        return marker(id, format, "length=${value.length}", name, mediaType)
    }

    private fun marker(id: String, format: String, position: String, name: String?, mediaType: String?): String {
        return buildString {
            append("[proxy_read_attachment id=$id format=$format $position")
            if (name != null) append(" name=${name.take(160)}")
            if (mediaType != null) append(" mime=${mediaType.take(100)}")
            append("]")
        }
    }

    private companion object {
        const val INLINE_LIMIT = 64 * 1024
    }
}
