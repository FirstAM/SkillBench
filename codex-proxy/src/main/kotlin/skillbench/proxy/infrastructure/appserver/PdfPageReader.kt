package skillbench.proxy.infrastructure.appserver

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import skillbench.proxy.application.readChunk
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO

internal data class AttachmentResult(val text: String, val imageUrl: String? = null, val success: Boolean = true)

// Parse only on a tool call. No PDFBox document or rendered page survives the read.
internal object PdfPageReader {
    private const val MAX_EDGE = 1600f

    fun read(bytes: ByteArray, page: Int, offset: Int, search: String?, asImage: Boolean): AttachmentResult {
        return try {
            Loader.loadPDF(bytes).use { document ->
                val pages = document.numberOfPages
                if (page !in 1..pages) {
                    return errorResult("PDF page out of range. pages=$pages")
                }
                if (!document.currentAccessPermission.canExtractContent()) {
                    return errorResult("PDF does not permit content extraction")
                }
                val header = "page=$page pages=$pages"
                val text = if (asImage) "" else extract(document, page)
                if (text.isBlank()) {
                    return AttachmentResult("$header image", render(document, page - 1))
                }
                val chunk = readChunk(text, offset, search)
                    ?: return errorResult("Invalid PDF text range or search")
                AttachmentResult("$header $chunk")
            }
        } catch (_: InvalidPasswordException) {
            errorResult("Password-protected PDF. Supply an unlocked copy.")
        } catch (_: IOException) {
            errorResult("Cannot read PDF page. The document may be damaged.")
        } catch (_: RuntimeException) {
            errorResult("Cannot decode PDF page")
        }
    }

    private fun extract(document: PDDocument, page: Int): String {
        val stripper = PDFTextStripper().apply {
            startPage = page
            endPage = page
            sortByPosition = true
        }
        return stripper.getText(document)
    }

    private fun render(document: PDDocument, index: Int): String {
        val box = document.getPage(index).cropBox
        val edge = maxOf(box.width, box.height)
        require(edge.isFinite() && edge > 0)
        val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
        val image = renderer.renderImage(index, minOf(MAX_EDGE / edge, 3f))
        try {
            val output = ByteArrayOutputStream()
            check(ImageIO.write(image, "png", output))
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray())
        } finally {
            image.flush()
        }
    }

    private fun errorResult(message: String) = AttachmentResult(message, success = false)
}
