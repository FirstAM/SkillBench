package skillbench.proxy

import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProxyModuleTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun respondsInAnthropicMessagesFormat() = testApplication {
        application { proxyModule { model, prompt -> "model=$model prompt=$prompt" } }

        val response = client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"sonnet","max_tokens":100,"messages":[{"role":"user","content":"привет"}]}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("message", body["type"]!!.jsonPrimitive.content)
        assertEquals("assistant", body["role"]!!.jsonPrimitive.content)
        assertEquals("end_turn", body["stop_reason"]!!.jsonPrimitive.content)
        val block = body["content"]!!.jsonArray.single().jsonObject
        assertEquals("text", block["type"]!!.jsonPrimitive.content)
        assertEquals("model=sonnet prompt=привет", block["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun includesSystemAndContentBlocksIntoPrompt() = testApplication {
        val prompts = mutableListOf<String>()
        application { proxyModule { _, prompt -> prompts.add(prompt); "ok" } }

        client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "model": "sonnet",
                  "system": "ты судья",
                  "messages": [{"role": "user", "content": [{"type": "text", "text": "оцени ответ"}]}]
                }
                """.trimIndent(),
            )
        }

        val prompt = prompts.single()
        assertTrue(prompt.startsWith("ты судья"))
        assertTrue(prompt.contains("оцени ответ"))
    }

    @Test
    fun returnsAnthropicStyleErrorOnEmptyMessages() = testApplication {
        application { proxyModule { _, _ -> "unused" } }

        val response = client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"sonnet","messages":[]}""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("error", body["type"]!!.jsonPrimitive.content)
        assertEquals("invalid_request_error", body["error"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun mapsCliFailureToApiError() = testApplication {
        application { proxyModule { _, _ -> throw CliFailedException("cli упал") } }

        val response = client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"sonnet","messages":[{"role":"user","content":"hi"}]}""")
        }

        assertEquals(HttpStatusCode.InternalServerError, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("api_error", body["error"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun respondsInOpenAiChatCompletionFormat() = testApplication {
        application { proxyModule { model, prompt -> "model=$model prompt=$prompt" } }

        val response = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"custom-model","messages":[{"role":"user","content":"привет"}]}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("chat.completion", body["object"]!!.jsonPrimitive.content)
        val choice = body["choices"]!!.jsonArray.single().jsonObject
        assertEquals("stop", choice["finish_reason"]!!.jsonPrimitive.content)
        val message = choice["message"]!!.jsonObject
        assertEquals("assistant", message["role"]!!.jsonPrimitive.content)
        assertEquals("model=custom-model prompt=привет", message["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun putsSystemRoleMessagesIntoPromptHead() = testApplication {
        val prompts = mutableListOf<String>()
        application { proxyModule { _, prompt -> prompts.add(prompt); "ok" } }

        client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "model": "m",
                  "messages": [
                    {"role": "system", "content": "ты судья"},
                    {"role": "user", "content": [{"type": "text", "text": "оцени"}]}
                  ]
                }
                """.trimIndent(),
            )
        }

        val prompt = prompts.single()
        assertTrue(prompt.startsWith("ты судья"))
        assertTrue(prompt.contains("оцени"))
    }

    @Test
    fun returnsOpenAiStyleError() = testApplication {
        application { proxyModule { _, _ -> throw CliFailedException("cli упал") } }

        val response = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"m","messages":[{"role":"user","content":"hi"}]}""")
        }

        assertEquals(HttpStatusCode.InternalServerError, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        val error = body["error"]!!.jsonObject
        assertEquals("api_error", error["type"]!!.jsonPrimitive.content)
        assertTrue("type" !in body, "у OpenAI-ошибки нет внешнего поля type")
    }

    @Test
    fun respondsInResponsesApiFormat() = testApplication {
        application { proxyModule { model, prompt -> "model=$model prompt=$prompt" } }

        val response = client.post("/v1/responses") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"gpt-x","input":"привет"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("response", body["object"]!!.jsonPrimitive.content)
        assertEquals("completed", body["status"]!!.jsonPrimitive.content)
        val output = body["output"]!!.jsonArray.single().jsonObject
        assertEquals("message", output["type"]!!.jsonPrimitive.content)
        val content = output["content"]!!.jsonArray.single().jsonObject
        assertEquals("output_text", content["type"]!!.jsonPrimitive.content)
        assertEquals("model=gpt-x prompt=привет", content["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun responsesSupportsInstructionsAndInputParts() = testApplication {
        val prompts = mutableListOf<String>()
        application { proxyModule { _, prompt -> prompts.add(prompt); "ok" } }

        client.post("/v1/responses") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "model": "m",
                  "instructions": "ты судья",
                  "input": [
                    {"role": "user", "content": [{"type": "input_text", "text": "оцени"}]}
                  ]
                }
                """.trimIndent(),
            )
        }

        val prompt = prompts.single()
        assertTrue(prompt.startsWith("ты судья"))
        assertTrue(prompt.contains("оцени"))
    }

    @Test
    fun appendsSchemaInstructionForChatResponseFormat() = testApplication {
        val prompts = mutableListOf<String>()
        application { proxyModule { _, prompt -> prompts.add(prompt); "{}" } }

        client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "model": "m",
                  "messages": [{"role": "user", "content": "оцени"}],
                  "response_format": {
                    "type": "json_schema",
                    "json_schema": {"name": "verdict", "strict": true, "schema": {"type": "object", "required": ["score"]}}
                  }
                }
                """.trimIndent(),
            )
        }

        val prompt = prompts.single()
        assertTrue(prompt.startsWith("оцени"))
        assertTrue(prompt.contains("JSON Schema"), "инструкция со схемой должна попасть в промпт")
        assertTrue(prompt.contains(""""required":["score"]"""))
    }

    @Test
    fun appendsSchemaInstructionForMessagesOutputFormat() = testApplication {
        val prompts = mutableListOf<String>()
        application { proxyModule { _, prompt -> prompts.add(prompt); "{}" } }

        client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "model": "sonnet",
                  "messages": [{"role": "user", "content": "оцени"}],
                  "output_format": {"type": "json_schema", "schema": {"type": "object", "required": ["score"]}}
                }
                """.trimIndent(),
            )
        }

        val prompt = prompts.single()
        assertTrue(prompt.startsWith("оцени"))
        assertTrue(prompt.contains("JSON Schema"), "инструкция со схемой должна попасть в промпт")
        assertTrue(prompt.contains(""""required":["score"]"""))
    }

    @Test
    fun servesOnlySelectedContract() = testApplication {
        application { proxyModule(Contract.ANTHROPIC) { _, _ -> "ok" } }

        val openAi = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"m","messages":[{"role":"user","content":"hi"}]}""")
        }
        assertEquals(HttpStatusCode.NotFound, openAi.status)

        val anthropic = client.post("/v1/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"m","messages":[{"role":"user","content":"hi"}]}""")
        }
        assertEquals(HttpStatusCode.OK, anthropic.status)
    }
}
