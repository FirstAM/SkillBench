package skillbench.proxy.api

private const val PREVIEW_LIMIT = 200

internal fun <T> TextOr<List<T>>?.textPreview(text: (T) -> String?): String {
    val parts = when (this) {
        null -> emptySequence()
        is TextOr.Text -> sequenceOf(this.text)
        is TextOr.Value -> value.asSequence().mapNotNull(text)
    }
    return preview(parts)
}

// Stop at the preview boundary even for a long message split into multiple blocks.
internal fun preview(parts: Sequence<String>, limit: Int = PREVIEW_LIMIT): String = buildString {
    var count = 0
    for (part in parts) {
        var spacing = isNotEmpty()
        var index = 0
        while (index < part.length) {
            val code = part.codePointAt(index)
            index += Character.charCount(code)
            if (Character.isISOControl(code) || Character.isWhitespace(code) || Character.isSpaceChar(code)) {
                spacing = isNotEmpty()
                continue
            }
            if (count + (if (spacing) 1 else 0) >= limit) {
                append('…')
                return@buildString
            }
            if (spacing) {
                append(' ')
                count++
                spacing = false
            }
            appendCodePoint(code)
            count++
        }
    }
}

// Use the same single-line text as the log. Keep whole words unless the first word alone is too long.
internal fun threadTitle(text: String): String {
    val words = text.split(' ', limit = 9).take(8).joinToString(" ")
    if (words.codePointCount(0, words.length) <= 80) {
        return words
    }
    val end = words.offsetByCodePoints(0, 80)
    val boundary = words.lastIndexOf(' ', end)
    return words.substring(0, if (boundary > 0) boundary else end)
}
