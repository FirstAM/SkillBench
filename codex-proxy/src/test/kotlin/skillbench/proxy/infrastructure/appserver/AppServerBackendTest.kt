package skillbench.proxy.infrastructure.appserver

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.domain.AvailableModel
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.SessionFiles
import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

class AppServerBackendTest {
    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private fun turn(text: String) = CompletionRequest("demo", text)

    private fun scenario(test: suspend (AppServerBackend, File) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("app-server-test").toFile()
        try {
            val script = dir.resolve("codex")
            script.writeText(requireNotNull(javaClass.getResource("/fake-app-server.sh")).readText())
            assertTrue(script.setExecutable(true))
            val codex = CodexCli(script.path, dir.toPath().resolve("home"))
            AppServerBackend(codex, FileSessionStore(SessionFiles(dir.toPath()))).use {
                test(it, dir.resolve("codex.log"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun File.awaitLines(condition: (List<String>) -> Boolean): List<String> = withTimeout(3000) {
        var lines = emptyList<String>()
        while (!condition(lines)) {
            delay(10)
            if (isFile) lines = readLines()
        }
        lines
    }

    @Test
    fun rpcDetailsExcludeCredentialsAndExtraLines() {
        val privateError = AppServerProtocol.Error(-32602, "Authorization: Bearer private")
        assertEquals("Codex turn/start failed (RPC code -32602)", privateError.failure("turn/start").message)
        val multiline = AppServerProtocol.Error(-32602, "Invalid input\nprivate")
        assertEquals("Codex turn/start failed (RPC code -32602): Invalid input", multiline.failure("turn/start").message)
    }

    @Test
    fun otherInvalidParamsSurfaceWithoutRetry() = scenario { runner, log ->
        val error = assertFailsWith<CodexFailure> { runner.complete(turn("invalid-effort"), null) }
        assertEquals("Codex turn/start failed (RPC code -32602): Unsupported effort", error.message)
        assertFalse("thread/inject_items" in log.readText())
    }

    @Test
    fun multilinePromptTravelsInOneCommand() = scenario { runner, log ->
        val prompt = (1..10_000).joinToString("\n") { "line $it" }
        assertEquals("done", runner.complete(turn(prompt), null).text)
        val command = log.readLines().single { "turn/start" in it }
        val params = Json.parseToJsonElement(command).jsonObject.getValue("params").jsonObject
        val input = params.getValue("input").jsonArray.single().jsonObject
        assertEquals(prompt, input.string("text"))
    }

    @Test
    fun modelListReadsAllPagesWithoutStartingAThread() = scenario { runner, log ->
        val models = runner.listModels()
        assertEquals(listOf(AvailableModel("alpha", "Alpha"), AvailableModel("beta", "beta")), models)
        val lines = log.readLines()
        assertEquals(2, lines.count { "model/list" in it })
        assertTrue(lines.none { "thread/" in it || "turn/" in it })

        assertEquals("done", runner.complete(turn("next"), null).text)
        assertEquals(1, log.readLines().count { it.startsWith("start ") })
    }

    @Test
    fun concurrentTurnsShareOneProcessAndFinishInReverseOrder() = scenario { runner, log ->
        coroutineScope {
            val first = async { runner.complete(turn("first-turn"), "low") }
            log.awaitLines { lines -> lines.any { "first-turn" in it } }
            val second = runner.complete(turn("second-turn"), "high")
            assertEquals("second", second.text)
            assertEquals("first", first.await().text)
        }
        val lines = log.awaitLines { lines -> lines.count { "thread/unsubscribe" in it } == 2 }
        assertEquals(1, lines.count { it.startsWith("start ") })
        val requests = lines.filter { it.startsWith("{") }.map { Json.parseToJsonElement(it).jsonObject }
        fun params(method: String) = requests.filter { it.string("method") == method }.map { it.getValue("params").jsonObject }
        assertEquals(1, params("initialize").size)
        val starts = params("thread/start")
        assertEquals(2, starts.size)
        assertTrue(starts.all { it["ephemeral"] == JsonPrimitive(true) && it.string("sandbox") == "read-only" })
        val turns = params("turn/start")
        assertEquals(listOf("low", "high"), turns.map { it.string("effort") })
        assertTrue(turns.all { "outputSchema" in it })
        assertEquals(setOf("thread-1", "thread-2"), turns.map { it.string("threadId") }.toSet())
        assertEquals(setOf("thread-1", "thread-2"), params("thread/unsubscribe").map { it.string("threadId") }.toSet())
    }

    @Test
    fun distinguishesMissingLoginFromAnEmptyAnswerWithoutLeakingTheErrorBody() = scenario { runner, log ->
        val auth = assertFailsWith<CodexFailure> { runner.complete(turn("unauthorized"), null) }
        val message = requireNotNull(auth.message)
        assertContains(message, "Codex 401 Unauthorized")
        assertContains(message, "CODEX_HOME")
        assertFalse(".codex-proxy/home" in message)
        assertContains(message, "codex login")
        assertFalse("secret" in message)

        val empty = assertFailsWith<CodexFailure> { runner.complete(turn("no-answer"), null) }
        assertEquals("Codex completed the turn without an answer", empty.message)
        assertEquals("done", runner.complete(turn("next"), null).text)
        assertEquals(1, log.readLines().count { it.startsWith("start ") })
    }

    @Test
    fun onlyReportsStructuredErrorsFromFailedTurns() {
        fun failure(status: String, info: String): String? {
            val payload = """{"turn":{"id":"t","status":"$status","error":{"message":"secret","codexErrorInfo":$info}}}"""
            val turn = AppServerProtocol.completedTurn(Json.parseToJsonElement(payload).jsonObject)
            return requireNotNull(turn).failure()?.message
        }

        assertContains(failure("failed", """"contextWindowExceeded"""")!!, "context window exceeded")
        assertEquals("Codex turn interrupted", failure("interrupted", "null"))
        assertEquals("Codex turn failed", failure("failed", """"unknown""""))
        assertEquals("Codex upstream HTTP 503", failure("failed", """{"httpConnectionFailed":{"httpStatusCode":503}}"""))
        assertNull(failure("completed", "null"))
    }

    @Test
    fun timeoutInterruptsOnlyThatTurn() = scenario { runner, log ->
        // A cold process may spend the entire deadline initializing, before a turn exists.
        assertEquals("done", runner.complete(turn("warmup"), null).text)
        val complete = CompleteRequest(runner, 1.seconds) { null }
        assertTrue(assertFailsWith<CodexFailure> { complete.execute(turn("hang")) }.timeout)
        val commands = log.awaitLines { lines -> lines.any { "turn/interrupt" in it } }
        val interrupt = commands.single { "turn/interrupt" in it }
        assertContains(interrupt, """"turnId":"turn-2"""")
        assertEquals("done", runner.complete(turn("next"), null).text)
        assertEquals(1, log.readLines().count { it.startsWith("start ") })
    }

    @Test
    fun nextRequestRestartsAfterCrashWithoutReplayingThePreviousTurn() = scenario { runner, log ->
        assertFailsWith<CodexFailure> { runner.complete(turn("crash"), null) }
        assertEquals("done", runner.complete(turn("next"), null).text)
        assertEquals(2, log.readLines().count { it.startsWith("start ") })
        assertEquals(1, log.readLines().count { "crash" in it })
    }
}
