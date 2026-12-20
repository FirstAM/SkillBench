package skillbench.proxy.infrastructure

import skillbench.proxy.application.SavedThread
import skillbench.proxy.domain.HistoryCheckpoint
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class FileSessionStoreTest {
    private val dir = Files.createTempDirectory("checkpoint-test").resolve("sessions")
    private val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    private val store = FileSessionStore(dir, clock)
    private val key = "a".repeat(64)
    private val thread = SavedThread("thread", HistoryCheckpoint(2, "b".repeat(64), listOf("call")), "turn")

    @AfterTest
    fun cleanup() {
        dir.parent.toFile().deleteRecursively()
    }

    @Test
    fun opensOnlyRequestedRecordsAndReplacesEachCheckpoint() {
        assertFalse(Files.exists(dir))
        assertNull(store.load(key))
        assertFalse(Files.exists(dir))
        store.save(key, thread)
        assertEquals(thread, FileSessionStore(dir, clock).load(key))
        val next = thread.copy(lastTurnId = "second", history = thread.history.copy(size = 4, callIds = emptyList()))
        store.save(key, next)
        assertEquals(next, FileSessionStore(dir, clock).load(key))
        assertEquals(listOf("$key.json"), dir.toFile().list()!!.toList())
    }

    @Test
    fun corruptWrongKeyOrExpiredCheckpointIsAMiss() {
        store.save(key, thread)
        val later = FileSessionStore(dir, Clock.offset(clock, Duration.ofHours(24)))
        assertNull(later.load(key))
        val otherKey = "f".repeat(64)
        Files.copy(dir.resolve("$key.json"), dir.resolve("$otherKey.json"))
        assertNull(store.load(otherKey))
        Files.writeString(dir.resolve("$key.json"), "{")
        assertNull(store.load(key))
        store.save(key, thread)
        assertEquals(thread, store.load(key))
    }
}
