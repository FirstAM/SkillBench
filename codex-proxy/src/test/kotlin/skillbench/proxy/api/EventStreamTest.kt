package skillbench.proxy.api

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.CodexFailure
import java.io.StringWriter
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class EventStreamTest {
    @Test
    fun opensImmediatelyAndPingsWithoutRestartingTheOperation() = runBlocking {
        for (ping in listOf(null, StreamEvent("""{"type":"ping"}""", "ping"))) {
            val writer = StringWriter()
            val finish = CompletableDeferred<Unit>()
            var starts = 0
            withTimeout(2000) {
                val stream = launch {
                    writer.streamEvents(ping, intervalMillis = 10) {
                        starts++
                        assertTrue(writer.toString().startsWith(": keep-alive\n\n"))
                        finish.await()
                        sequenceOf(StreamEvent("done"))
                    }
                }
                val heartbeat = if (ping == null) ": keep-alive\n\n" else "event: ping\ndata: ${ping.data}\n\n"
                while (!writer.toString().contains(heartbeat.repeat(3))) {
                    delay(5)
                }
                finish.complete(Unit)
                stream.join()
            }
            assertEquals(1, starts)
            assertTrue(writer.toString().endsWith("data: done\n\n"))
        }
    }

    private suspend fun ApplicationTestBuilder.postStream(path: String, data: String): JsonObject {
        val response = client.post(path) {
            contentType(ContentType.Application.Json)
            setBody(data)
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Text.EventStream, response.contentType()?.withoutParameters())
        val body = response.bodyAsText()
        assertTrue(body.startsWith(": keep-alive\n\n"))
        assertFalse("[DONE]" in body || "message_stop" in body || "response.completed" in body)
        val event = body.lines().single { it.startsWith("data: ") }
        return Json.parseToJsonElement(event.removePrefix("data: ")).jsonObject
    }

    private val request = """{"model":"demo","stream":true,"messages":[{"role":"user","content":"hello"}]}"""

    @Test
    fun anthropicTimeoutCancelsTheOperationAndClosesWithAnError() = testApplication {
        val cancelled = CompletableDeferred<Unit>()
        val backend = CodexBackend { _, _ ->
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val complete = CompleteRequest(backend, 50.milliseconds) { null }
        application { codexModule(ApiContract.ANTHROPIC, complete = complete::execute) }
        val error = postStream("/v1/messages", request)
        assertTrue(cancelled.isCompleted)
        assertEquals(JsonPrimitive("error"), error["type"])
        assertContains(error.getValue("error").jsonObject.getValue("message").jsonPrimitive.content, "timed out")
    }

    @Test
    fun openAiUsesTheErrorFormatOfEachEndpoint() = testApplication {
        application { codexModule(ApiContract.OPENAI) { throw CodexFailure("timeout", timeout = true) } }
        val chat = postStream("/v1/chat/completions", request)
        assertEquals(JsonPrimitive("timeout"), chat.getValue("error").jsonObject["message"])
        val response = postStream("/responses", """{"model":"demo","input":"hello","stream":true}""")
        assertEquals(JsonPrimitive("error"), response["type"])
        assertEquals(JsonPrimitive("timeout"), response["message"])
        assertEquals(JsonPrimitive(0), response["sequence_number"])
    }
}
