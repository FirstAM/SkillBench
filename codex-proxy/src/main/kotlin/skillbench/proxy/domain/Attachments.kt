package skillbench.proxy.domain

internal data class ImageInput(val messageIndex: Int, val url: String)

// The harness resends history on every request. Keep readable content only for the current turn.
internal class Attachments(
    val images: List<ImageInput> = emptyList(),
    val files: Map<String, String> = emptyMap(),
    val pdfs: Map<String, ByteArray> = emptyMap(),
) {
    fun after(skipped: Int) = Attachments(images.filter { it.messageIndex >= skipped }, files, pdfs)
}
