package skillbench.proxy.infrastructure.appserver

import kotlinx.coroutines.runBlocking
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.api.wireJson
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.FileUsageStore
import java.nio.file.Files
import kotlin.test.*

class AppServerPersistenceTest {
    private val dir = Files.createTempDirectory("resume-test")
    private val script = dir.resolve("codex").toFile()
    private val log = dir.resolve("codex.log").toFile()
    private val records = dir.resolve("sessions")
    private val question = """{"role":"user","content":"private question"}"""
    private val followUp = """$question,{"role":"assistant","content":"done"},{"role":"user","content":"next"}"""

    private val usage = dir.resolve("usage")
    private fun backend() = AppServerBackend(
        script.path, FileSessionStore(records), usageStore = FileUsageStore(usage),
    )

    private fun sessionTotal(): TokenUsage {
        val key = request(question).conversation!!.sessionKey
        return wireJson.decodeFromString(Files.readString(usage.resolve("$key.json")))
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
            val file = records.toFile().listFiles()!!.single()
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
            assertContains(commands, """"excludeTurns":true""")
            assertFalse("private question" in commands)
            val checkpoint = FileSessionStore(records).load(next.conversation!!.key)!!
            assertEquals("turn-2", checkpoint.lastTurnId)
            assertEquals(4, checkpoint.history.size)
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
