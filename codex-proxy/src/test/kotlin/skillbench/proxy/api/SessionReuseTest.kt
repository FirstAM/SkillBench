package skillbench.proxy.api

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.*
import skillbench.proxy.application.RecordingSessionStore
import skillbench.proxy.application.SavedThread
import skillbench.proxy.application.ThreadClient
import skillbench.proxy.application.ThreadManager
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ThreadConfig
import skillbench.proxy.domain.ToolCall
import kotlin.test.*

class SessionReuseTest {
    private val turns = mutableListOf<Pair<String, String>>()
    private val configs = mutableListOf<ThreadConfig>()
    private val closed = mutableListOf<String>()
    private var answer = CompletionResult("reply")
    private val client = object : ThreadClient {
        private var count = 0
        override suspend fun startThread(config: ThreadConfig, persistent: Boolean): String {
            configs.add(config)
            return "t${++count}"
        }

        override suspend fun resumeThread(thread: SavedThread, config: ThreadConfig) = false

        override suspend fun startTurn(threadId: String, request: CompletionRequest, effort: String?): String {
            turns.add(threadId to request.prompt)
            manager.onAgentMessage(threadId, "turn", "raw")
            manager.onTurnCompleted(threadId, "turn", true)
            return "turn"
        }

        override fun interrupt(threadId: String, turnId: String) = error("Unexpected interruption")
        override fun unsubscribe(threadId: String) {
            closed.add(threadId)
        }
    }
    private val manager: ThreadManager = ThreadManager(client, RecordingSessionStore()) { _, _ -> answer }

    @AfterTest
    fun close() {
        manager.onDisconnect(CodexFailure("shutdown"))
    }

    private fun ApplicationTestBuilder.installProxy(contract: ApiContract) {
        application { codexModule(contract) { manager.complete(it, null) } }
    }

    private suspend fun ApplicationTestBuilder.send(path: String, session: String?, payload: String) {
        val response = client.post(path) {
            contentType(ContentType.Application.Json)
            if (session != null) {
                val name = when (path) {
                    "/v1/messages" -> "X-Claude-Code-Session-Id"
                    "/v1/chat/completions" -> "X-OpenCode-Session-Id"
                    else -> "session_id"
                }
                header(name, session)
            }
            setBody(payload)
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private val question = """{"role":"user","content":"old prompt"}"""
    private val reply = """{"role":"assistant","content":"reply"}"""
    private val next = """{"role":"user","content":"next"}"""
    private fun anthropic(history: String) = """{"model":"demo","system":"rules","messages":[$history]}"""

    @Test
    fun anthropicAdvancesWindowByAllNewMessagesAndTheAssistantAnswer() = testApplication {
        installProxy(ApiContract.ANTHROPIC)
        val path = "/v1/messages"
        val block = """{"role":"user","content":[{"type":"text","text":"old prompt","cache_control":{"type":"ephemeral"}}]}"""
        send(path, "s", anthropic(block))
        val history = """$question,$reply,$next,{"role":"system","content":"extra"}"""
        send(path, "s", anthropic(history))
        send(path, "s", anthropic("""$history,$reply,{"role":"user","content":"last"}"""))
        assertEquals(listOf("t1", "t1", "t1"), turns.map { it.first })
        val second = turns[1].second
        assertContains(second, "next")
        assertContains(second, "extra")
        assertFalse("old prompt" in second || "rules" in second || "reply" in second)
        assertContains(turns.last().second, "last")
        assertFalse("extra" in turns.last().second)
    }

    @Test
    fun openAiInstructionsBelongToTheThreadAndChangesPreventReuse() = testApplication {
        installProxy(ApiContract.OPENAI)
        val rules = """{"role":"system","content":"first rule"},
            {"role":"developer","content":[{"type":"text","text":"second rule"}]}"""
        val path = "/v1/chat/completions"
        send(path, "s", """{"model":"demo","messages":[$rules,$question]}""")
        val second = """{"model":"demo","messages":[$rules,$question,$reply,$next]}"""
        send(path, "s", second)
        val third = """{"model":"demo","messages":[$rules,$question,$reply,$next,$reply,$next]}"""
        send(path, "s", third.replace("first rule", "changed rule"))
        assertEquals(listOf("t1", "t1", "t2"), turns.map { it.first })
        assertTrue(turns.none { "rule" in it.second || "Simulate" in it.second })
        assertFalse("old prompt" in turns[1].second)
        assertContains(turns.last().second, "old prompt")
        assertContains(configs.first().developerInstructions!!, "first rule\n\nsecond rule")
        assertContains(configs.last().developerInstructions!!, "changed rule")
        assertTrue(configs.none { "old prompt" in it.developerInstructions!! })
    }

    @Test
    fun responsesCombineTopLevelAndMessageInstructionsWithoutPromotingUserInput() = testApplication {
        installProxy(ApiContract.OPENAI)
        val first = """{"model":"demo","instructions":"top rule","input":[
            {"type":"message","role":"developer","content":[{"type":"input_text","text":"extra rule"}]},
            $question]}"""
        send("/responses", null, first)
        assertContains(configs.single().developerInstructions!!, "top rule\n\nextra rule")
        assertFalse("old prompt" in configs.single().developerInstructions!!)
        assertFalse("rule" in turns.single().second)
        assertContains(turns.single().second, "old prompt")
    }

    @Test
    fun summaryWithRecentMessagesStartsANewThreadWithinTheSameSession() = testApplication {
        installProxy(ApiContract.ANTHROPIC)
        val path = "/v1/messages"
        send(path, "s", anthropic(question))
        send(path, "s", anthropic("$question,$reply,$next"))

        val compacted = """{"role":"user","content":"summary"},$reply,$next,$reply,{"role":"user","content":"continue"}"""
        send(path, "s", anthropic(compacted))
        send(path, "s", anthropic("""$compacted,$reply,{"role":"user","content":"last"}"""))

        assertEquals(listOf("t1", "t1", "t2", "t2"), turns.map { it.first })
        val restarted = turns[2].second
        assertContains(restarted, "summary")
        assertContains(restarted, "next")
        assertContains(restarted, "continue")
        assertFalse("old prompt" in restarted)
        val delta = turns.last().second
        assertContains(delta, "last")
        assertFalse("summary" in delta || "next" in delta)
    }

    @Test
    fun changedHistoryReplayAndMissingSessionUseFreshThreads() = testApplication {
        installProxy(ApiContract.ANTHROPIC)
        val path = "/v1/messages"
        val followUp = anthropic("$question,$reply,$next")
        send(path, "a", anthropic(question))
        send(path, "a", followUp.replace("reply", "different"))
        send(path, "a", followUp)
        send(path, "a", followUp)
        send(path, "a", anthropic(question))
        send(path, "b", followUp)
        send(path, "a", followUp.replace("rules", "updated"))
        send(path, "a", followUp.replace("demo", "other"))
        send(path, null, anthropic(question))
        send(path, null, followUp)
        assertEquals(turns.size, turns.map { it.first }.distinct().size)
        assertTrue(turns.all { "old prompt" in it.second })
        assertTrue(closed.containsAll(listOf("t1", "t9", "t10")))
    }

    private fun toolAnswer() = CompletionResult("", listOf(
        ToolCall("read", buildJsonObject { put("path", "file") }, "call_42"),
    ))

    @Test
    fun openCodeServiceCallDoesNotReplaceMainThread() = testApplication {
        installProxy(ApiContract.OPENAI)
        val path = "/v1/chat/completions"
        val tools = """"tools":[{"type":"function","function":{"name":"read","description":"read a file"}}]"""
        val first = """{"model":"demo",$tools,"messages":[$question]}"""
        answer = toolAnswer()
        send(path, "s", first)
        answer = CompletionResult("ok")
        send(path, "s", """{"model":"demo","messages":[{"role":"user","content":"title"}]}""")
        val second = """{"model":"demo",$tools,"messages":[$question,
            {"role":"assistant","content":null,"tool_calls":[{"id":"call_42","type":"function",
            "function":{"name":"read","arguments":"{\"path\": \"file\"}"}}]},
            {"role":"tool","tool_call_id":"call_42","content":"tool result"}]}"""
        send(path, "s", second)
        assertEquals(listOf("t1", "t2", "t1"), turns.map { it.first })
        val delta = turns.last().second
        assertContains(delta, "tool result")
        assertFalse("old prompt" in delta || "read a file" in delta)
        send(path, "s", second.replace("read a file", "changed tool"))
        assertEquals("t3", turns.last().first)
    }

    @Test
    fun piChecksTheToolResultIdAndKeepsCallOutputOnly() = testApplication {
        installProxy(ApiContract.OPENAI)
        val tools = """"tools":[{"type":"function","name":"read"}]"""
        val first = """{"model":"demo",$tools,"input":[$question]}"""
        val second = """{"model":"demo",$tools,"input":[$question,
            {"type":"function_call","id":"fc_1","call_id":"call_42","name":"read","arguments":"{\"path\":\"file\"}"},
            {"type":"function_call_output","call_id":"call_42","output":"file data"}]}"""
        answer = toolAnswer()
        send("/responses", "a", first)
        send("/responses", "b", first)
        answer = CompletionResult("ok")
        send("/v1/responses", "a", second)
        val delta = turns.last().second
        assertContains(delta, "file data")
        assertFalse("old prompt" in delta || "arguments" in delta)
        send("/responses", "b", second.replace("""42","output""", """99","output"""))
        assertEquals(listOf("t1", "t2", "t1", "t3"), turns.map { it.first })
    }
}
