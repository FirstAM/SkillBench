package skillbench.proxy.api

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.openai.ChatRequest
import skillbench.proxy.api.openai.ResponsesRequest
import skillbench.proxy.domain.*
import kotlin.test.*

class RequestLogTest {
    private val request = """{"model":"alpha","system":"private-rules","messages":[{"role":"user","content":"private-prompt"}],
        "tools":[{"name":"read","input_schema":{"type":"object"}}]}"""
    private val recent = RecentContexts()
    private val lines = mutableListOf<String>()

    private fun input(json: String = request, session: String? = "X-Claude-Code-Session-Id:secret-id") =
        wireJson.decodeFromString<AnthropicRequest>(json).prepare(session)

    private fun log(debug: Boolean = false) = RequestLog("/v1/messages", debug, lines::add, lines::add)

    @Test
    fun correlatesRequestCompactionAndResponseWithTextPreviews() {
        val log = log()
        val turn = log.received(input(), recent)
        val context = turn.conversation!!.context
        val observer = turn.observer!!
        observer.selected("t1", ThreadReason.NEW_CONTEXT, 0, turn.prompt)
        observer.compacted("turn1")
        val tool = ToolCall("Read", buildJsonObject { put("path", "private-path") })
        log.completed(CompletionResult("private-answer", listOf(tool), usage = TokenUsage(100, 25, 30, 8))) {
            error("Only debug mode should serialize the response")
        }
        assertEquals(3, lines.size)
        val requestId = lines.first().lines()[1].substringAfterLast("request_id=")
        assertTrue(requestId.matches(Regex("[a-f0-9]{8}")))
        val ids = "session=${context.sessionId} thread=t1"
        val key = "context=${context.contextId}"
        for (line in lines) {
            assertFalse("private-rules" in line || "secret-id" in line || "private-path" in line)
            assertFalse("DEBUG" in line || "input_schema" in line || "messages\"" in line)
        }
        assertEquals(
            listOf(
                "→ REQUEST $ids NEW (создан новый тред) $key",
                "  Claude Code alpha | tools=1 | messages[received=1 skipped=0 sent=1] | request_id=$requestId",
                "  Prompt: private-prompt",
            ),
            lines.first().lines(),
        )
        assertEquals("◆ COMPACTION $ids $key turn=turn1 | request_id=$requestId", lines[1])
        val response = lines.last()
        assertTrue(response.startsWith("← RESPONSE $ids $key | 200 OK | "))
        assertContains(response, "ms | tokens=125 (in=100 out=25 cached=30 reasoning_tokens=8)")
        assertTrue(response.endsWith(" | calls=Read | text=private-answer | request_id=$requestId"))
        assertEquals(1, response.lines().size)
    }

    @Test
    fun showsThreadStatusNextToTheThreadId() {
        val decisions = mapOf(
            ThreadReason.HISTORY_CHANGED to "NEW (создан новый тред)",
            ThreadReason.RESUME_FAILED to "NEW (создан новый тред)",
            ThreadReason.EXEC to "NEW (создан новый тред)",
            ThreadReason.CONTINUATION to "REUSED",
            ThreadReason.NO_SESSION to "ISOLATED (сессия не определена)",
            ThreadReason.BUSY to "ISOLATED (контекст занят)",
        )
        for ((reason, explanation) in decisions) {
            val log = log()
            val turn = log.received(input(), recent)
            log.selected("t1", reason, 0, turn.prompt)
            assertContains(lines.last().lines().first(), "thread=t1 $explanation context=")
        }
    }

    @Test
    fun previewsOnlyLatestUserTextWithoutBreakingUnicodeOrLogLines() {
        val text = "snippet\n" + "x".repeat(39) + "🚀" + "secret-tail"
        val history = input("""{"model":"alpha","messages":[
            {"role":"user","content":"old message"},{"role":"assistant","content":"old reply"},
            {"role":"user","content":[{"type":"text","text":"snippet\n"},{"type":"text","text":"${text.drop(8)}"}]}]}""")
        val log = log()
        log.received(history, recent)
        log.selected("t2", ThreadReason.CONTINUATION, 2, """{"messages":[]}""")
        log.completed(CompletionResult(text)) { error("unexpected serialization") }
        assertContains(lines.first(), "messages[received=3 skipped=2 sent=1]")
        for (line in lines) {
            assertContains(line, "snippet " + "x".repeat(39) + "🚀…")
            assertFalse("secret-tail" in line || "old message" in line || "old reply" in line)
        }
    }

    @Test
    fun keepsQuotedTextReadable() {
        val log = log()
        val turn = log.received(input(request.replace("private-prompt", """\"hello\"""")), recent)
        log.selected("t1", ThreadReason.NEW_CONTEXT, 0, turn.prompt)
        log.completed(CompletionResult("\"hello\"")) { error("unexpected serialization") }
        assertTrue(lines.first().endsWith("Prompt: \"hello\""))
        assertContains(lines.last(), "| text=\"hello\" | request_id=")
    }

    @Test
    fun debugIncludesTheFullHistoryInstructionsSentDeltaAndResponse() {
        val log = log(debug = true)
        val history = input(request.replace("private-prompt", "x".repeat(210) + "history-tail"))
        log.received(history, recent)
        log.selected("t2", ThreadReason.CONTINUATION, 1, """{"messages":["new"]}""")
        val text = "y".repeat(205) + "answer-tail"
        log.completed(CompletionResult(text)) { """{"text":"$text"}""" }
        assertContains(lines.first(), "private-rules")
        assertContains(lines.first(), "input_schema")
        assertContains(lines.first(), "history-tail")
        assertContains(lines.first(), """ sent={"messages":["new"]}""")
        assertContains(lines.last(), "answer-tail")
        assertFalse("secret-id" in lines.first())
    }

    @Test
    fun shortensUuidIdsAndEscapesLineBreaksInsideDebugData() {
        val thread = "01a295b9-4073-7241-b6ee-b40d9c38b221"
        for (debug in listOf(false, true)) {
            lines.clear()
            val log = log(debug)
            val turn = log.received(input(), recent)
            log.selected(thread, ThreadReason.RESTORED, 1, "{\n\"messages\":[]\n}")
            log.compacted(thread)
            log.completed(CompletionResult("yes\r\nno\u2028next")) { "{\"text\":\"yes\u2028no\"}" }
            val expected = if (debug) thread else "9c38b221"
            for (line in lines) {
                assertContains(line, "thread=$expected ")
                assertFalse(line.any { it in "\r\u2028\u2029" })
            }
            assertEquals(if (debug) 4 else 3, lines.first().lines().size)
            assertEquals(1, lines[1].lines().size)
            assertEquals(1, lines.last().lines().size)
            assertContains(lines.first().lines()[0], "thread=$expected RESTORED context=")
            val requestId = lines.first().lines()[1].substringAfterLast("request_id=")
            assertTrue(lines.last().endsWith(" | request_id=$requestId"))
            assertContains(lines[1], "turn=$expected")
            assertContains(lines.last(), "yes no next")
            if (debug) {
                assertContains(lines.first(), "history=${turn.prompt}")
                assertContains(lines.last(), "yes\\u2028no")
            }
        }
    }

    @Test
    fun distinguishesRequestsFromTheSameSession() {
        val first = log()
        val a = first.received(input(), recent)
        first.selected("t1", ThreadReason.NEW_CONTEXT, 0, a.prompt)
        val second = log()
        val noTools = wireJson.decodeFromString<AnthropicRequest>(request).copy(tools = emptyList())
        val b = second.received(noTools.prepare("X-Claude-Code-Session-Id:secret-id"), recent)
        second.selected("t2", ThreadReason.NEW_CONTEXT, 0, b.prompt)
        val previousId = lines.first().lines()[1].substringAfterLast("request_id=")
        assertContains(lines.last(), "since=$previousId changed=tools:1→0")
        assertContains(lines.last(), "session=${a.conversation!!.context.sessionId} thread=t2")
    }

    @Test
    fun chatAndResponsesExtractStringsAndBlocksWithoutSystemText() {
        val chat = wireJson.decodeFromString<ChatRequest>("""{"model":"demo","messages":[
            {"role":"system","content":"secret"},{"role":"user","content":[
            {"type":"image_url","image_url":{"url":"private"}},{"type":"text","text":"Hello"},
            {"type":"text","text":"world"}]}]}""")
        assertEquals("Hello world", chat.prepare().promptPreview)
        val direct = wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":"Привет"}""")
        assertEquals("Привет", direct.prepare().promptPreview)
        val responses = wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":[
            {"type":"message","role":"developer","content":"secret"},
            {"role":"user","content":[{"type":"input_text","text":"next"}]}]}""")
        assertEquals("next", responses.prepare().promptPreview)
    }

    @Test
    fun toolOnlyTurnsNeverPreviewToolPayloadsOrAnOlderPrompt() {
        val anthropic = input("""{"model":"demo","messages":[{"role":"user","content":"old"},
            {"role":"user","content":[{"type":"tool_result","tool_use_id":"1","content":"secret"}]}]}""")
        val chat = wireJson.decodeFromString<ChatRequest>("""{"model":"demo","messages":[
            {"role":"tool","content":"secret","tool_call_id":"1"}]}""").prepare()
        val responses = wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":[
            {"type":"function_call_output","call_id":"1","output":"secret"}]}""").prepare()
        for (request in listOf(anthropic, chat, responses)) {
            assertEquals("[tool result]", request.promptPreview)
        }
        val call = ToolCall("read", buildJsonObject { put("argument", "secret") })
        log().completed(CompletionResult("", listOf(call))) { error("unexpected serialization") }
        assertContains(lines.single(), " | calls=read | request_id=")
        assertFalse("secret" in lines.single())
    }

    @Test
    fun noticesSystemAndSchemaChangesEvenWithTheSameToolCount() {
        log().received(input(), recent)
        val next = input(request.replace("private-rules", "new").replace("read", "write"))
        val log = log()
        val turn = log.received(next, recent)
        log.selected("t2", ThreadReason.NEW_CONTEXT, 0, turn.prompt)
        assertContains(lines.single(), "changed=system,tool-definitions")
        assertNull(recent.changes("other", input(session = "different").completion.conversation!!.context))
    }

    @Test
    fun timeoutAndFailureKeepIdentifiersAndSanitizeReasons() {
        val log = log()
        val turn = log.received(input(session = null), recent)
        log.selected("tmp", ThreadReason.NO_SESSION, 0, turn.prompt)
        log.failed(HttpStatusCode.GatewayTimeout, "failed\nnext", 17)
        assertContains(lines.last(), "← TIMEOUT")
        assertContains(lines.last(), " | 504 Gateway Timeout | ")
        assertContains(lines.last(), "session=none thread=tmp")
        assertContains(lines.last(), "exit_code=17")
        val requestId = lines.first().lines()[1].substringAfterLast("request_id=")
        assertTrue(lines.last().endsWith("reason=failed?next | request_id=$requestId"))
        assertEquals(1, lines.last().lines().size)
        log().failed(HttpStatusCode.BadRequest, "bad input")
        assertContains(lines.last(), "thread=unassigned")
        assertContains(lines.last(), " | 400 Bad Request | ")
        assertEquals(1, lines.last().lines().size)
    }
}
