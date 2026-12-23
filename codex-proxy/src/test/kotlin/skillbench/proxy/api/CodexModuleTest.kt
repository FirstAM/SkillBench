package skillbench.proxy.api

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.*
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.ToolCall
import kotlin.test.*

class CodexModuleTest {
    private val request = """{"model":"alpha","messages":[{"role":"user","content":"read"}],
        "tools":[{"name":"read","input_schema":{"type":"object"}}]}"""
    private val chat = """{"model":"alpha","messages":[{"role":"user","content":"read"}],
        "tools":[{"type":"function","function":{"name":"read","parameters":{"type":"object"}}}]}"""
    private val input = """{"model":"beta","input":"read","tools":[{"type":"function","name":"read"}]}"""
    private val tool = CompletionResult("", listOf(ToolCall("read", buildJsonObject { put("path", "test.txt") }, "call_42")))

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.send(path: String, data: String) = client.post(path) {
        contentType(ContentType.Application.Json)
        setBody(data)
    }

    private suspend fun HttpResponse.json() = Json.parseToJsonElement(bodyAsText()).jsonObject

    @Test
    fun anthropicRoundTripPreservesHistoryAndModel() = testApplication {
        application {
            codexModule(ApiContract.ANTHROPIC) { turn ->
                assertEquals("alpha", turn.model)
                if ("tool_result" in turn.prompt) {
                    assertContains(turn.prompt, "call_42")
                    assertContains(turn.prompt, "sample text")
                    CompletionResult("done")
                } else {
                    assertContains(turn.developerInstructions!!, "input_schema")
                    assertFalse("input_schema" in turn.prompt)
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

    private suspend fun ApplicationTestBuilder.stream(path: String, data: String): List<JsonObject> {
        val result = send(path, data.dropLast(1) + ""","stream":true}""")
        assertEquals(ContentType.Text.EventStream, result.contentType()?.withoutParameters())
        val lines = result.bodyAsText().lines().filter { it.startsWith("data: ") }
        if (path.endsWith("completions")) {
            assertEquals("data: [DONE]", lines.last())
        }
        return lines.filterNot { it.endsWith("[DONE]") }.map { Json.parseToJsonElement(it.drop(6)).jsonObject }
    }

    private val metered = CompletionResult("ok", usage = TokenUsage(100, 25, 30, 8, 10))

    @Test
    fun anthropicSeparatesCacheReadsAndWritesFromUncachedInput() = testApplication {
        application { codexModule(ApiContract.ANTHROPIC) { metered } }
        val usage = send("/v1/messages", request).json().getValue("usage").jsonObject
        assertEquals("60", usage.string("input_tokens"))
        assertEquals("30", usage.string("cache_read_input_tokens"))
        assertEquals("10", usage.string("cache_creation_input_tokens"))
        assertEquals("25", usage.string("output_tokens"))
        val events = stream("/v1/messages", request)
        val start = events.first().getValue("message").jsonObject.getValue("usage").jsonObject
        assertEquals("0", start.string("output_tokens"))
        assertEquals(usage, events.single { it.string("type") == "message_delta" }["usage"])
    }

    @Test
    fun openAiIncludesDetailsAndOnlyStreamsChatUsageWhenRequested() = testApplication {
        application { codexModule(ApiContract.OPENAI) { metered } }
        val path = "/v1/chat/completions"
        val usage = send(path, chat).json().getValue("usage").jsonObject
        assertEquals("100", usage.string("prompt_tokens"))
        assertEquals("25", usage.string("completion_tokens"))
        assertEquals("125", usage.string("total_tokens"))
        assertEquals("30", usage.getValue("prompt_tokens_details").jsonObject.string("cached_tokens"))
        assertEquals("8", usage.getValue("completion_tokens_details").jsonObject.string("reasoning_tokens"))
        assertTrue(stream(path, chat).all { it["usage"] == JsonNull })
        val options = chat.dropLast(1) + ""","stream_options":{"include_usage":true}}"""
        val events = stream(path, options)
        assertTrue(events.last().getValue("choices").jsonArray.isEmpty())
        assertEquals(usage, events.last()["usage"])
        val responseUsage = send("/responses", input).json().getValue("usage").jsonObject
        assertEquals("125", responseUsage.string("total_tokens"))
        assertEquals("30", responseUsage.getValue("input_tokens_details").jsonObject.string("cached_tokens"))
        assertEquals("8", responseUsage.getValue("output_tokens_details").jsonObject.string("reasoning_tokens"))
        val completed = stream("/responses", input).last().getValue("response").jsonObject
        assertEquals(responseUsage, completed["usage"])
    }

    @Test
    fun streamsAnthropicToolUse() = testApplication {
        application { codexModule(ApiContract.ANTHROPIC) { tool } }
        val messages = stream("/v1/messages", request)
        assertEquals(listOf("message_start", "content_block_start", "content_block_delta", "content_block_stop",
            "message_delta", "message_stop"), messages.map { it.string("type") })
        assertEquals("""{"path":"test.txt"}""", messages[2].getValue("delta").jsonObject.string("partial_json"))
    }

    @Test
    fun streamsOpenAiToolCalls() = testApplication {
        application { codexModule(ApiContract.OPENAI) { tool } }
        val choices = stream("/v1/chat/completions", chat).map { it.getValue("choices").jsonArray.single().jsonObject }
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
            codexModule(ApiContract.OPENAI) { turn ->
                assertContains(turn.prompt, "call_42")
                CompletionResult(turn.model)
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
    fun oversizedInputReturnsNonRetryableError() = testApplication {
        application { codexModule(ApiContract.ANTHROPIC) { throw CodexFailure("input_too_large", inputTooLarge = true) } }
        val response = send("/v1/messages", request)
        assertEquals(413, response.status.value)
        assertContains(response.bodyAsText(), "input_too_large")
    }

    @Test
    fun rejectsInvalidInputAndMapsFailures() = testApplication {
        application { codexModule(ApiContract.ANTHROPIC) { throw CodexFailure("timeout", timeout = true) } }
        assertEquals("ok", client.get("/health").bodyAsText())
        for (data in listOf("{", "{}", """{"model":"a","messages":[]}""", request.replace("alpha", "--help"))) {
            assertEquals(HttpStatusCode.BadRequest, send("/v1/messages", data).status)
        }
        val timeout = send("/v1/messages", request)
        assertEquals(HttpStatusCode.GatewayTimeout, timeout.status)
        assertEquals("error", timeout.json().string("type"))
        assertEquals(HttpStatusCode.NotFound, send("/v1/responses", input).status)
        assertEquals(HttpStatusCode.NotFound, send("/responses", input).status)
        assertEquals(HttpStatusCode.NotFound, send("/v1/chat/completions", chat).status)
    }

    @Test
    fun openAiRejectsAnthropicRoutesAndMapsErrors() = testApplication {
        application { codexModule(ApiContract.OPENAI) { throw CodexFailure("unavailable") } }
        assertEquals(HttpStatusCode.NotFound, send("/v1/messages", request).status)
        val failed = send("/v1/responses", input)
        assertEquals(HttpStatusCode.BadGateway, failed.status)
        assertEquals(setOf("error"), failed.json().keys)
        val previous = input.dropLast(1) + ""","previous_response_id":"old"}"""
        assertEquals(HttpStatusCode.BadRequest, send("/responses", previous).status)
        assertEquals(HttpStatusCode.BadRequest, send("/v1/chat/completions", request).status)
    }

    @Test
    fun anthropicPreservesNestedContentAndToolChoice() = testApplication {
        application {
            codexModule(ApiContract.ANTHROPIC) { turn ->
                assertEquals(listOf("read"), turn.allowedTools)
                assertTrue(turn.toolRequired)
                val instructions = assertNotNull(turn.developerInstructions)
                for (value in listOf("private system", "input_schema", "tool_choice")) {
                    assertContains(instructions, value)
                    assertFalse(value in turn.prompt)
                }
                for (value in listOf("nested", "is_error", "call_42")) {
                    assertContains(turn.prompt, value)
                    assertFalse(value in instructions)
                }
                assertFalse("not-for-model" in turn.prompt || "not-for-model" in instructions)
                tool
            }
        }
        val result = send("/v1/messages", """{
            "model":"alpha","system":[{"type":"text","text":"private system"}],
            "metadata":{"user_id":"not-for-model"},
            "messages":[{"role":"user","content":[{"type":"tool_result","tool_use_id":"call_42",
            "is_error":true,"content":[{"type":"text","text":"nested"}]}]}],
            "tools":[{"name":"read","input_schema":{"type":"object"}},{"name":"other"}],
            "tool_choice":{"type":"tool","name":"read"}
        }""")
        assertEquals(HttpStatusCode.OK, result.status)
        assertEquals(JsonNull, result.json()["stop_sequence"])
    }

    @Test
    fun openAiPreservesArgumentStringsAndToolChoices() = testApplication {
        application {
            codexModule(ApiContract.OPENAI) { turn ->
                assertEquals(listOf("read"), turn.allowedTools)
                assertTrue(turn.toolRequired)
                assertContains(turn.prompt, "call_42")
                assertContains(turn.prompt, "arguments")
                tool
            }
        }
        val completion = send("/v1/chat/completions", """{
            "model":"alpha","messages":[{"role":"assistant","content":null,"tool_calls":[
            {"id":"call_42","type":"function","function":{"name":"read","arguments":"{}"}}]}],
            "tools":[{"type":"function","function":{"name":"read"}}],"tool_choice":"required"
        }""").json()
        val message = completion.getValue("choices").jsonArray.single().jsonObject.getValue("message").jsonObject
        assertEquals(JsonNull, message["content"])
        assertTrue("index" !in message.getValue("tool_calls").jsonArray.single().jsonObject)
        val response = send("/v1/responses", """{
            "model":"alpha","input":[{"type":"function_call","call_id":"call_42","arguments":"{}","name":"read"}],
            "tools":[{"type":"function","name":"read"}],"tool_choice":{"type":"function","name":"read"}
        }""").json()
        val output = response.getValue("output").jsonArray.single().jsonObject
        assertEquals("function_call", output.string("type"))
        assertEquals("call_42", output.string("call_id"))
    }
}
