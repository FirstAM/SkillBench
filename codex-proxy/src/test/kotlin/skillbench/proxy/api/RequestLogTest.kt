package skillbench.proxy.api

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.anthropic.MessagesReply
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ToolCall
import kotlin.test.*

class RequestLogTest {
    private val request = """{"model":"alpha","system":"private-rules","messages":[{"role":"user","content":"read"}],
        "tools":[{"name":"read","input_schema":{"type":"object"}}]}"""

    @Test
    fun onlyDebugLogsIncludePayloads() {
        val data = request.replaceFirst("read", "private-prompt")
        val input = wireJson.decodeFromString<AnthropicRequest>(data).prepare()
        val answer = CompletionResult("private-answer", listOf(ToolCall("Read", buildJsonObject { put("path", "private-path") })))
        val body = MessagesReply(input.completion.model, answer).body
        for (debug in listOf(false, true)) {
            val lines = mutableListOf<String>()
            val log = RequestLog("/v1/messages", debug, lines::add, lines::add)
            log.received(input)
            log.completed(answer) { wireJson.encodeToString(body) }
            val output = lines.joinToString("\n")
            assertEquals(1, lines.map { it.substringBefore(' ') }.distinct().size)
            assertContains(output, "POST /v1/messages model=alpha prompt=${input.completion.prompt.length} chars tools=1 stream=false")
            assertContains(output, "200 OK duration=")
            assertContains(output, "response=14 chars")
            assertContains(output, "tool_call=Read")
            for (secret in listOf("private-rules", "private-prompt", "private-answer", "private-path")) {
                assertEquals(debug, secret in output)
            }
        }
    }

    @Test
    fun logsExitCodeAndKeepsErrorsOnOneLine() {
        val lines = mutableListOf<String>()
        val log = RequestLog("/responses", false, lines::add, lines::add)
        log.failed(HttpStatusCode.BadGateway, "failed\nnext", 17)
        assertContains(lines.single(), "502 Bad Gateway POST /responses duration=")
        assertContains(lines.single(), "exit_code=17 reason=failed?next")
    }
}
