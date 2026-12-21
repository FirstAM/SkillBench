package skillbench.proxy.api

import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.openai.ChatRequest
import skillbench.proxy.api.openai.ResponsesRequest
import kotlin.test.*

class ThreadTitleTest {
    private fun ProviderRequest.title() = prepare("session_id:test").completion.conversation!!.threadName

    @Test
    fun usesPlainWordsAcrossAllContracts() {
        val chat = wireJson.decodeFromString<ChatRequest>("""{"model":"demo","messages":[
            {"role":"system","content":"private"},
            {"role":"user","content":"старый вопрос"},
            {"role":"user","content":[{"type":"text","text":"Проверь\nсборку"},{"type":"text","text":"проекта"}]}]}""")
        val response = wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":"Проверь сборку проекта"}""")
        val anthropic = wireJson.decodeFromString<AnthropicRequest>("""{"model":"demo","messages":[
            {"role":"user","content":"Проверь сборку проекта"},
            {"role":"assistant","content":"private"},
            {"role":"user","content":[{"type":"tool_result","tool_use_id":"1","content":"private"}]}]}""")
        for (request in listOf(chat, response, anthropic)) {
            assertEquals("Проверь сборку проекта", request.title())
        }
    }

    @Test
    fun avoidsToolDataAndCutsAtWordBoundaries() {
        val request = wireJson.decodeFromString<ResponsesRequest>("""{"model":"demo","input":[
            {"type":"function_call_output","call_id":"1","output":"private"}]}""")
        assertNull(request.title())
        assertEquals("one two three four five six seven eight", threadTitle("one two three four five six seven eight nine"))
        assertEquals("short", threadTitle("short " + "x".repeat(90)))
        assertEquals("🚀".repeat(80), threadTitle("🚀".repeat(81)))
    }
}
