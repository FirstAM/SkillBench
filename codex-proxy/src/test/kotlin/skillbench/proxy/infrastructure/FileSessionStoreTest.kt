package skillbench.proxy.infrastructure

import kotlinx.serialization.json.*
import skillbench.proxy.application.SavedThread
import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.SessionContext
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class FileSessionStoreTest {
    private val dir = Files.createTempDirectory("checkpoint-test")
    private val files = SessionFiles(dir)
    private val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    private val store = FileSessionStore(files, clock)
    private val context = SessionContext("a".repeat(64), "b".repeat(64), "demo", 11, "messages", "Claude Code", "", "")
    private val thread = SavedThread("thread", HistoryCheckpoint(2, "c".repeat(64), listOf("call")), "turn")
    private val contexts = dir.resolve("sessions/aaaaaaaaaaaa/contexts")
    private val file = contexts.resolve("bbbbbbbb.json")

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun opensOnlyRequestedRecordsAndReplacesEachCheckpoint() {
        assertNull(store.load(context))
        assertFalse(Files.exists(dir.resolve("sessions")))
        store.save(context, thread)
        assertEquals(thread, FileSessionStore(files, clock).load(context))
        val next = thread.copy(lastTurnId = "second", history = thread.history.copy(size = 4, callIds = emptyList()))
        store.save(context, next)
        assertEquals(next, store.load(context))
        val record = Json.parseToJsonElement(Files.readString(file)).jsonObject
        assertEquals(JsonPrimitive("demo"), record["model"])
        assertEquals(JsonPrimitive(11), record["toolCount"])
        assertEquals(JsonPrimitive(4), record["messageCount"])
        assertEquals(JsonPrimitive(0), record["savedAtMillis"])
        assertEquals(JsonPrimitive(thread.id), record["threadId"])
        assertEquals(listOf("bbbbbbbb.json"), contexts.toFile().list()!!.toList())
    }

    @Test
    fun oldFlatCheckpointCanBeResumedAndUpgradedLazily() {
        val old = files.legacyCheckpoint(context.key)
        Files.createDirectories(old.parent)
        Files.writeString(old, """{"key":"${context.key}","threadId":"thread","lastTurnId":"turn",
            "messageCount":2,"fingerprint":"${thread.history.fingerprint}","callIds":["call"],"savedAtMillis":0}""")
        assertEquals(thread, store.load(context))
        assertFalse(Files.exists(file))
        val next = thread.copy(lastTurnId = "second")
        store.save(context, next)
        assertTrue(Files.exists(file))
        assertEquals(next, store.load(context))
        Files.writeString(file, "{")
        assertNull(store.load(context))
    }

    @Test
    fun separateContextsShareOneSessionWithoutOverwritingEachOther() {
        val second = context.copy(key = "d".repeat(64))
        store.save(context, thread)
        store.save(second, thread.copy(id = "two"))
        assertEquals("two", store.load(second)?.id)
        assertEquals("thread", store.load(context)?.id)
        val collision = context.copy(key = context.contextId + "f".repeat(56))
        assertNull(store.load(collision))
        store.save(collision, thread.copy(id = "wrong"))
        assertEquals(thread, store.load(context))
        assertFailsWith<IllegalArgumentException> { store.load(context.copy(sessionKey = "../")) }
        assertFailsWith<IllegalArgumentException> { store.save(context.copy(key = "../"), thread) }
    }

    @Test
    fun corruptWrongKeyOrExpiredCheckpointIsAMiss() {
        store.save(context, thread)
        val later = FileSessionStore(files, Clock.offset(clock, Duration.ofHours(24)))
        assertNull(later.load(context))
        val other = context.copy(key = "f".repeat(64))
        Files.copy(file, contexts.resolve("ffffffff.json"))
        assertNull(store.load(other))
        Files.writeString(file, "{")
        assertNull(store.load(context))
        store.save(context, thread)
        assertEquals(thread, store.load(context))
    }
}
