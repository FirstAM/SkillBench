package skillbench.proxy.infrastructure.appserver

import kotlinx.coroutines.runBlocking
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.wireJson
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.FileUsageStore
import skillbench.proxy.infrastructure.SessionFiles
import java.nio.file.Files
import kotlin.test.*

class AppServerPersistenceTest {
    private val dir = Files.createTempDirectory("resume-test")
    private val script = dir.resolve("codex").toFile()
    private val log = dir.resolve("codex.log").toFile()
    private val files = SessionFiles(dir)
    private val question = """{"role":"user","content":"private question"}"""
    private val followUp = """$question,{"role":"assistant","content":"done"},{"role":"user","content":"next"}"""

    private fun backend() = AppServerBackend(
        CodexCli(script.path, dir.resolve("home")), FileSessionStore(files), usageStore = FileUsageStore(files),
    )

    private fun sessionTotal(): TokenUsage {
        val key = request(question).conversation!!.sessionKey
        return wireJson.decodeFromString(Files.readString(files.directory(key).resolve("usage.json")))
    }

    private fun request(history: String, sessionId: String = "test-session") =
        wireJson.decodeFromString<AnthropicRequest>("""{"model":"demo","system":"private rules","messages":[$history]}""").let {
            it.prepare(sessionId).completion
        }

    @BeforeTest
    fun firstTurn() = runBlocking {
        script.writeText(requireNotNull(javaClass.getResource("/fake-app-server.sh")).readText())
        assertTrue(script.setExecutable(true))
        backend().use { server ->
            val first = server.complete(request(question), null)
            assertEquals(TokenUsage(10, 1), first.usage)
            assertEquals(first.usage, sessionTotal())
            assertContains(log.readText(), """"ephemeral":false""")
            checkInstructions("thread/start")
            val commands = log.readLines()
            val name = commands.single { "thread/name/set" in it }
            assertContains(name, """"name":"private question"""")
            assertContains(name, """"threadId":"thread-1"""")
            assertTrue(commands.indexOf(name) < commands.indexOfFirst { "turn/start" in it })
            assertEquals(1, commands.count { "turn/start" in it })
            val context = request(question).conversation!!.context
            val file = files.directory(context.sessionKey).resolve("contexts/${context.contextId}.json").toFile()
            assertContains(file.readText(), "turn-1")
            assertFalse("private question" in file.readText())
            assertFalse("private rules" in file.readText())
        }
        log.writeText("")
    }

    private fun checkInstructions(method: String) {
        val lines = log.readLines()
        val setup = lines.single { method in it }
        assertContains(setup, "developerInstructions")
        assertContains(setup, "private rules")
        assertContains(setup, "Never run tools yourself")
        assertFalse("private question" in setup || "baseInstructions" in setup)
        val turn = lines.single { "turn/start" in it }
        assertFalse("private rules" in turn || "Never run tools yourself" in turn)
    }

    @Test
    fun oversizedDeltaStaysInRestoredThread() = runBlocking {
        val next = request(followUp.replace("next", "oversized"))
        backend().use { server ->
            assertEquals("done", server.complete(next, "high").text)
        }
        val commands = log.readLines()
        val injection = commands.single { "thread/inject_items" in it }
        assertContains(injection, "oversized")
        assertFalse("private question" in injection)
        assertContains(injection, "\"threadId\":\"thread-1\"")
        val turns = commands.filter { "turn/start" in it }
        assertEquals(2, turns.size)
        assertFalse("oversized" in turns.last())
        assertContains(turns.last(), "high")
        assertContains(turns.last(), "outputSchema")
        assertEquals("turn-2", FileSessionStore(files).load(next.conversation!!.context)?.lastTurnId)
    }

    @Test
    fun unsupportedInjectionReportsBothErrorsAndDiscardsStaleCheckpoint() = runBlocking {
        val next = request(followUp.replace("next", "oversized"))
        dir.resolve("codex.unsupported").toFile().createNewFile()
        backend().use { server ->
            val error = assertFailsWith<CodexFailure> { server.complete(next, null) }
            assertTrue(error.inputTooLarge)
            assertContains(error.message!!, "actual_chars=1200000")
            assertContains(error.message!!, "Input exceeds maximum length.")
            assertContains(error.message!!, "Unknown method")
        }
        assertNull(FileSessionStore(files).load(next.conversation!!.context))
    }

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun resumesOnlyTheMatchingSessionAndWritesBeforeClosing() = runBlocking {
        backend().use { server ->
            assertEquals("", log.readText())
            server.complete(request(question, "other-session"), null)
            assertFalse("thread/resume" in log.readText() || "thread/turns/list" in log.readText())
            log.writeText("")
            val next = request(followUp)
            val result = server.complete(next, null)
            assertEquals(TokenUsage(10, 1), result.usage)
            assertEquals(TokenUsage(20, 2), sessionTotal())
            val window = result.window!!
            assertTrue(window.restored)
            assertEquals(3..3, window.sent)
            val commands = log.readText()
            assertContains(commands, "thread/turns/list")
            assertContains(commands, """"itemsView":"notLoaded"""")
            assertContains(commands, "thread/resume")
            checkInstructions("thread/resume")
            assertFalse("thread/name/set" in commands)
            assertContains(commands, """"excludeTurns":true""")
            assertFalse("private question" in commands)
            val checkpoint = FileSessionStore(files).load(next.conversation!!.context)!!
            assertEquals("turn-2", checkpoint.lastTurnId)
            assertEquals(4, checkpoint.history.size)
        }
    }

    @Test
    fun reusingAThreadDoesNotReplaceItsTitle() = runBlocking {
        backend().use { server ->
            server.complete(request(question, "new-session"), null)
            server.complete(request(followUp, "new-session"), null)
            val lines = log.readLines()
            assertEquals(1, lines.count { "thread/name/set" in it })
            assertEquals(2, lines.count { "turn/start" in it })
        }
    }

    @Test
    fun changedPrefixDoesNotReadOrResumeCodexHistory() = runBlocking {
        backend().use { server ->
            val changed = request(followUp.replace("private question", "changed"))
            assertFalse(server.complete(changed, null).window!!.reused)
            assertEquals(TokenUsage(20, 2), sessionTotal())
            assertFalse("thread/turns/list" in log.readText() || "thread/resume" in log.readText())
        }
    }

    @Test
    fun mismatchedLastTurnStartsOverWithoutResuming() = runBlocking {
        dir.resolve("codex.stale").toFile().createNewFile()
        backend().use { server ->
            assertFalse(server.complete(request(followUp), null).window!!.reused)
            assertContains(log.readText(), "thread/turns/list")
            assertFalse("thread/resume" in log.readText())
            assertContains(log.readText(), "private question")
        }
    }

    @Test
    fun rejectedResumeFallsBackToFullHistory() = runBlocking {
        dir.resolve("codex.rejected").toFile().createNewFile()
        backend().use { server ->
            assertFalse(server.complete(request(followUp), null).window!!.reused)
            assertContains(log.readText(), "thread/resume")
            assertContains(log.readText(), "private question")
        }
    }
}
