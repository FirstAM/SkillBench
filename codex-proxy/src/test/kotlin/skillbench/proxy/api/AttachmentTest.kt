package skillbench.proxy.api

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.*
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.openai.ChatRequest
import skillbench.proxy.api.openai.ResponsesRequest
import skillbench.proxy.application.AttachmentReader
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.infrastructure.appserver.AppServerProtocol
import java.util.Base64
import kotlin.test.*

class AttachmentTest {
    @Test
    fun anthropicBrowserSnapshotKeepsLargeImagesAndTextOutOfThePrompt() = testApplication {
        val png = "AAAA".repeat(300_000)
        val snapshot = "z".repeat(1_462_277) + "marker"
        application {
            codexModule(ApiContract.ANTHROPIC) { request ->
                assertTrue(request.prompt.length < 1024)
                assertContains(request.prompt, "call_browser")
                assertContains(request.prompt, "продолжи")
                val files = request.attachments.files
                val id = files.keys.single()
                assertContains(request.prompt, id)
                assertEquals(snapshot, files.getValue(id))
                assertTrue(AttachmentReader(files).read(id, 0, "marker")!!.endsWith("\nmarker"))
                val params = AppServerProtocol.turnStart("thread", request, "high")
                val input = params.getValue("input").jsonArray
                assertEquals(2, input.size)
                assertEquals(request.prompt, input[0].jsonObject.getValue("text").jsonPrimitive.content)
                assertEquals(JsonPrimitive("image"), input[1].jsonObject["type"])
                assertEquals(JsonPrimitive("data:image/png;base64,$png"), input[1].jsonObject["url"])
                CompletionResult("ok")
            }
        }
        val response = client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"demo","messages":[{"role":"user","content":[
                {"type":"tool_result","tool_use_id":"call_browser","content":[
                  {"type":"text","text":"$snapshot"},
                  {"type":"image","source":{"type":"base64","media_type":"image/png","data":"$png"}}
                ]},{"type":"text","text":"продолжи"}]}]}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertContains(response.bodyAsText(), "ok")
    }

    @Test
    fun chatReferencesAreStableAndTheWindowOnlyForwardsNewImages() {
        fun request(png: String, extra: String = "") = wireJson.decodeFromString<ChatRequest>(
            """{"model":"demo","messages":[{"role":"system","content":"instructions"},
            {"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,$png"}},
            {"type":"file","file":{"filename":"data.txt","file_data":"aGVsbG8="}}]}$extra]}""",
        ).prepareForAppServer("test").completion

        val first = request("YWJj")
        val saved = first.conversation!!.checkpoint(CompletionResult("yes"))
        val extra = """,{"role":"assistant","content":"yes"},{"role":"user","content":[
          {"type":"image_url","image_url":{"url":"data:image/png;base64,ZGVm"}}]}"""
        val second = request("YWJj", extra)
        assertNotNull(second.conversation!!.continuation(saved))
        assertEquals("hello", first.attachments.files.values.single())
        assertFalse("aGVsbG8=" in first.prompt)
        val delta = second.attachments.after(saved.size)
        assertEquals(first.attachments.files, delta.files)
        assertEquals("data:image/png;base64,ZGVm", delta.images.single().url)
        assertNull(request("eHl6", extra).conversation!!.continuation(saved))
    }

    @Test
    fun responsesSupportsSeveralFilesAndDoesNotInterpretPaths() {
        val raw = """{"model":"demo","input":[{"type":"function_call_output","call_id":"c","output":[
            {"type":"input_file","filename":"../../secret","file_data":"data:text/plain;base64,aGVsbG8="},
            {"type":"input_file","filename":"opaque","file_data":"data:application/octet-stream;base64,/wA="},
            {"type":"input_image","image_url":"data:image/png;base64,QUJD"}]}]}"""
        val turn = wireJson.decodeFromString<ResponsesRequest>(raw).prepareForAppServer(null).completion
        assertEquals(setOf("hello", "/wA="), turn.attachments.files.values.toSet())
        assertEquals(1, turn.attachments.images.size)
        assertContains(turn.prompt, "format=base64")
        assertFalse("aGVsbG8=" in turn.prompt || "/wA=" in turn.prompt || "QUJD" in turn.prompt)
        assertNull(AttachmentReader(turn.attachments.files).read("../../secret", 0, null))
    }

    @Test
    fun documentsDecodeUtf8AndRejectBrokenDataOrUnknownFileIds() {
        val text = "Привет!"
        val data = Base64.getEncoder().encodeToString(text.toByteArray())
        fun request(source: String) = wireJson.decodeFromString<AnthropicRequest>(
            """{"model":"demo","messages":[{"role":"user","content":[{"type":"document","source":$source}]}]}""",
        ).prepareForAppServer(null).completion

        val turn = request("""{"type":"base64","media_type":"text/plain","data":"$data"}""")
        assertEquals(text, turn.attachments.files.values.single())
        assertFailsWith<IllegalArgumentException> { request("""{"type":"base64","data":"!"}""") }
        assertFailsWith<IllegalArgumentException> { request("""{"type":"file","file_id":"unavailable"}""") }
    }

    @Test
    fun combinedToolResultsStayBoundedWithoutDroppingTheLastMessage() {
        val content = "x".repeat(40_000)
        val results = (1..32).joinToString(",") {
            """{"role":"tool","tool_call_id":"$it","content":"$it$content"}"""
        }
        val chat = wireJson.decodeFromString<ChatRequest>(
            """{"model":"demo","messages":[$results,{"role":"user","content":"continue"}]}""",
        )
        val turn = chat.prepareForAppServer(null).completion
        assertTrue(turn.prompt.length < 65_536)
        assertEquals(31, turn.attachments.files.size)
        assertContains(turn.prompt, "continue")
        assertTrue(chat.prepare().completion.prompt.length > 1_048_576)
    }

    @Test
    fun turnRejectsOversizedContextWithoutRetryingAsARegularServerFailure() {
        val json = """{"turn":{"id":"a","status":"failed","error":{"codexErrorInfo":"contextWindowExceeded"}}}"""
        val turn = AppServerProtocol.completedTurn(wireJson.parseToJsonElement(json).jsonObject)
        assertTrue(requireNotNull(turn?.failure()).inputTooLarge)
    }

    @Test
    fun chunksRespectSurrogateBoundariesAndRejectInvalidOffsets() {
        val value = "x".repeat(8191) + "🚀 end"
        val reader = AttachmentReader(mapOf("file" to value))
        val first = reader.read("file", 0, null)!!
        assertContains(first, "next=8191 ")
        val last = reader.read("file", 8191, null)!!
        assertEquals(value, first.substringAfter('\n') + last.substringAfter('\n'))
        assertContains(last, "next=EOF")
        assertNull(reader.read("file", -1, null))
        assertNull(reader.read("file", Int.MAX_VALUE, null))
    }
}
