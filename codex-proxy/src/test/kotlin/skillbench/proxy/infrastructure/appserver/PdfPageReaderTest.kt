package skillbench.proxy.infrastructure.appserver

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.openai.ChatRequest
import skillbench.proxy.api.openai.ResponsesRequest
import skillbench.proxy.api.wireJson
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.*

class PdfPageReaderTest {
    private fun pdf(locked: Boolean = false): ByteArray = PDDocument().use { document ->
        val text = PDPage()
        document.addPage(text)
        PDPageContentStream(document, text).use {
            it.beginText()
            it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
            it.newLineAtOffset(45f, 600f)
            it.showText("First page marker")
            it.endText()
        }
        val scan = PDPage(PDRectangle(2000f, 1000f))
        document.addPage(scan)
        val raster = BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB)
        PDPageContentStream(document, scan).use {
            it.drawImage(LosslessFactory.createFromImage(document, raster), 0f, 0f, 1000f, 1000f)
        }
        if (locked) {
            document.protect(StandardProtectionPolicy("owner", "password", AccessPermission()))
        }
        val output = ByteArrayOutputStream()
        document.save(output)
        output.toByteArray()
    }

    @Test
    fun acceptsTheSameFileInAllThreeContractsAndPreservesItOnContinuation() {
        val bytes = pdf()
        val data = Base64.getEncoder().encodeToString(bytes)
        val requests = listOf(
            wireJson.decodeFromString<AnthropicRequest>("""{"model":"demo","messages":[{"role":"user","content":[
                {"type":"document","source":{"type":"base64","media_type":"application/pdf","data":"$data"}}]}]}"""),
            wireJson.decodeFromString<ChatRequest>("""{"model":"demo","messages":[{"role":"user","content":[
                {"type":"file","file":{"filename":"REPORT.PDF","file_data":"$data"}}]}]}"""),
            wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":[{"role":"user","content":[
                {"type":"input_file","file_data":"data:application/pdf;base64,$data"}]}]}"""),
        )
        val ids = requests.map {
            val request = it.prepareForAppServer("test").completion
            val file = request.attachments.after(1).pdfs.entries.single()
            assertContentEquals(bytes, file.value)
            assertContains(request.prompt, "id=${file.key} format=pdf")
            assertFalse(data in request.prompt)
            assertTrue(request.attachments.files.isEmpty())
            file.key
        }
        assertEquals(1, ids.distinct().size)
    }

    @Test
    fun readsOnlyTheRequestedPageAndSupportsSearchAndOffsets() {
        val bytes = pdf()
        val result = PdfPageReader.read(bytes, 1, 0, "marker", false)
        assertTrue(result.success)
        assertNull(result.imageUrl)
        assertContains(result.text, "page=1 pages=2 offset=11 next=EOF")
        assertContains(result.text, "\nmarker")
        assertFalse("First page" in result.text)
        assertContains(PdfPageReader.read(bytes, 1, 6, null, false).text, "\npage marker")
        assertNotNull(PdfPageReader.read(bytes, 1, 0, null, true).imageUrl)
    }

    @Test
    fun rendersTheScanAsABoundedImage() {
        val result = PdfPageReader.read(pdf(), 2, 0, null, false)
        assertTrue(result.success)
        assertEquals("page=2 pages=2 image", result.text)
        val url = assertNotNull(result.imageUrl)
        assertTrue(url.startsWith("data:image/png;base64,"))
        val image = ImageIO.read(Base64.getDecoder().decode(url.substringAfter(',')).inputStream())
        assertEquals(1600, image.width)
        assertEquals(800, image.height)
        assertNotEquals(image.getRGB(100, 100), image.getRGB(1200, 100))
    }

    @Test
    fun reportsInvalidPagesDamagedFilesAndLockedDocuments() {
        val bytes = pdf()
        for (page in listOf(0, 3)) {
            assertFalse(PdfPageReader.read(bytes, page, 0, null, false).success)
        }
        val invalid = PdfPageReader.read("%PDF-broken".toByteArray(), 1, 0, null, false)
        assertFalse(invalid.success)
        assertFalse("broken" in invalid.text)
        val locked = PdfPageReader.read(pdf(locked = true), 1, 0, null, true)
        assertFalse(locked.success)
        assertContains(locked.text, "Password-protected")
        assertNull(locked.imageUrl)
    }
}
