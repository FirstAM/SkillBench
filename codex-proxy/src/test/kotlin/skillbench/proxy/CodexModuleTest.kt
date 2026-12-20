package skillbench.proxy

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.nio.file.Files
import kotlin.test.*

class CodexModuleTest {
    private val request = """{"model":"alpha","messages":[{"role":"user","content":"read"}],
        "tools":[{"name":"read","input_schema":{"type":"object"}}]}"""
    private val input = """{"model":"beta","input":"read","tools":[{"type":"function","name":"read"}]}"""
    private val tool = Answer("", listOf(ToolCall("read", obj("path" to "test.txt"), "call_42")))

    private suspend fun ApplicationTestBuilder.send(path: String, data: String) = client.post(path) {
        contentType(ContentType.Application.Json)
        setBody(data)
    }

    private suspend fun HttpResponse.json() = Json.parseToJsonElement(bodyAsText()).jsonObject

    @Test
    fun anthropicRoundTripPreservesHistoryAndModel() = testApplication {
        application {
            codexModule { turn ->
                assertEquals("alpha", turn.model)
                if ("tool_result" in turn.prompt) {
                    assertContains(turn.prompt, "call_42")
                    assertContains(turn.prompt, "sample text")
                    Answer("done")
                } else {
                    assertContains(turn.prompt, "input_schema")
                    tool
                }
            }
        }
        val first = send("/v1/messages", request).json()
        assertEquals("tool_use", first.string("stop_reason"))
        val block = first.getValue("content").jsonArray.single().jsonObject
        assertEquals("call_42", block.string("id"))
        assertEquals("test.txt", block.getValue("input").jsonObject.string("path"))
        val next = send("/v1/messages", """{"model":"alpha","messages":[
            {"role":"assistant","content":[$block]},
            {"role":"user","content":[{"type":"tool_result","tool_use_id":"call_42","content":"sample text"}]}]}""").json()
        assertEquals("end_turn", next.string("stop_reason"))
        assertEquals("done", next.getValue("content").jsonArray.single().jsonObject.string("text"))
    }

    @Test
    fun streamsNativeEventsForAllClients() = testApplication {
        application { codexModule { tool } }
        suspend fun stream(path: String, data: String): List<JsonObject> {
            val result = send(path, data.dropLast(1) + ""","stream":true}""")
            assertEquals(ContentType.Text.EventStream, result.contentType()?.withoutParameters())
            val lines = result.bodyAsText().lines().filter { it.startsWith("data: ") }
            if (path.endsWith("completions")) {
                assertEquals("data: [DONE]", lines.last())
            }
            return lines.filterNot { it.endsWith("[DONE]") }.map { Json.parseToJsonElement(it.drop(6)).jsonObject }
        }
        val messages = stream("/v1/messages", request)
        assertEquals(listOf("message_start", "content_block_start", "content_block_delta", "content_block_stop",
            "message_delta", "message_stop"), messages.map { it.string("type") })
        assertEquals("""{"path":"test.txt"}""", messages[2].getValue("delta").jsonObject.string("partial_json"))
        val choices = stream("/v1/chat/completions", request).map { it.getValue("choices").jsonArray.single().jsonObject }
        assertEquals("tool_calls", choices.last().string("finish_reason"))
        val call = choices[1].getValue("delta").jsonObject.getValue("tool_calls").jsonArray.single().jsonObject
        assertEquals("read", call.getValue("function").jsonObject.string("name"))
        val responses = stream("/responses", input)
        assertEquals("response.created", responses.first().string("type"))
        assertEquals("response.completed", responses.last().string("type"))
        assertTrue(responses.any { it.string("type") == "response.function_call_arguments.delta" })
        assertEquals(responses.indices.toList(), responses.map { it.getValue("sequence_number").jsonPrimitive.int })
    }

    @Test
    fun changesModelsAndRetainsOpenAiToolResults() = testApplication {
        application {
            codexModule { turn ->
                assertContains(turn.prompt, "call_42")
                Answer(turn.model)
            }
        }
        val chat = send("/v1/chat/completions", """{"model":"a","messages":[
            {"role":"tool","tool_call_id":"call_42","content":"result"}]}""").json()
        val message = chat.getValue("choices").jsonArray.first().jsonObject.getValue("message").jsonObject
        assertEquals("a", message.string("content"))
        val response = send("/v1/responses", """{"model":"b","input":[
            {"type":"function_call_output","call_id":"call_42","output":"result"}]}""").json()
        assertEquals("b", response.string("model"))
        assertEquals("completed", response.string("status"))
    }

    @Test
    fun rejectsInvalidInputAndMapsFailures() = testApplication {
        application { codexModule { throw CodexFailure("timeout", timeout = it.model == "alpha") } }
        assertEquals("ok", client.get("/health").bodyAsText())
        for (data in listOf("{", "{}", """{"model":"a","messages":[]}""", request.replace("alpha", "--help"))) {
            assertEquals(HttpStatusCode.BadRequest, send("/v1/messages", data).status)
        }
        val timeout = send("/v1/messages", request)
        assertEquals(HttpStatusCode.GatewayTimeout, timeout.status)
        assertEquals("error", timeout.json().string("type"))
        assertEquals(HttpStatusCode.BadGateway, send("/v1/responses", input).status)
    }

    @Test
    fun validatesToolNamesAndArgumentObjects() {
        val turn = Turn(Endpoint.MESSAGES, Json.parseToJsonElement(request).jsonObject)
        val valid = """{"text":"","calls":[{"name":"read","arguments":"{}"}]}"""
        assertEquals("read", turn.decode(valid).calls.single().name)
        for (bad in listOf("bad", "{}", valid.replace("read", "write"), valid.replace("{}", "[]"))) {
            assertFailsWith<CodexFailure> { turn.decode(bad) }
        }
    }

    @Test
    fun selectsConfiguredThenBundledThenPathBinary() {
        val dir = Files.createTempDirectory("codex-selection").toFile()
        try {
            val cli = dir.resolve("codex")
            assertEquals("codex", resolveCodexBinary(null, true, cli))
            assertEquals("codex", resolveCodexBinary(null, true, dir))
            cli.writeText("#!/bin/sh")
            assertEquals("codex", resolveCodexBinary(null, true, cli))
            assertTrue(cli.setExecutable(true))
            assertEquals("custom", resolveCodexBinary("custom", true, cli))
            assertEquals(cli.absolutePath, resolveCodexBinary(null, true, cli))
            assertEquals(cli.absolutePath, resolveCodexBinary("  ", true, cli))
            assertEquals("codex", resolveCodexBinary(null, false, cli))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun onlyDebugLogsIncludePayloads() {
        val data = request.replaceFirst("read", "private-prompt")
        val turn = Turn(Endpoint.MESSAGES, Json.parseToJsonElement(data).jsonObject)
        val answer = Answer("private-answer", listOf(ToolCall("Read", obj("path" to "private-path"))))
        val body = Messages(turn.model, answer).body
        for (debug in listOf(false, true)) {
            val lines = mutableListOf<String>()
            val log = RequestLog("/v1/messages", debug, lines::add, lines::add)
            log.received(turn)
            log.completed(answer, body)
            val output = lines.joinToString("\n")
            assertEquals(1, lines.map { it.substringBefore(' ') }.distinct().size)
            assertContains(output, "POST /v1/messages model=alpha prompt=${turn.prompt.length} chars tools=1 stream=false")
            assertContains(output, "200 OK duration=")
            assertContains(output, "response=14 chars")
            assertContains(output, "tool_call=Read")
            for (secret in listOf("private-prompt", "private-answer", "private-path")) {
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

    @Test
    fun cliUsesStdinAndEnforcesTimeout() = runBlocking {
        val dir = Files.createTempDirectory("fake-codex").toFile()
        try {
            val fake = dir.resolve("codex")
            fake.writeText("""#!/bin/sh
                |set -eu
                |while [ "$1" != "--model" ]; do shift; done
                |test "$2" = alpha
                |test -s "$4"
                |grep -q input_schema
                |echo '{"text":"ok","calls":[]}'
            """.trimMargin())
            fake.setExecutable(true)
            val turn = Turn(Endpoint.MESSAGES, Json.parseToJsonElement(request).jsonObject)
            assertEquals("ok", CodexCliRunner(fake.path).complete(turn).text)
            fake.writeText("#!/bin/sh\necho 'model_not_found sensitive' >&2\nexit 17\n")
            val failure = assertFailsWith<CodexFailure> { CodexCliRunner(fake.path).complete(turn) }
            assertEquals(17, failure.exitCode)
            assertEquals("Codex failed for alpha (model unavailable)", failure.message)
            fake.writeText("#!/bin/sh\nexec sleep 30\n")
            assertTrue(assertFailsWith<CodexFailure> { CodexCliRunner(fake.path, 1).complete(turn) }.timeout)
        } finally {
            dir.deleteRecursively()
        }
    }
}
