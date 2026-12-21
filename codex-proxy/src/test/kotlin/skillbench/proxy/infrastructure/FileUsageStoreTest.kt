package skillbench.proxy.infrastructure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import skillbench.proxy.domain.TokenUsage
import java.nio.file.Files
import kotlin.test.*

class FileUsageStoreTest {
    private val dir = Files.createTempDirectory("usage-test")
    private val key = "a".repeat(64)
    private val files = SessionFiles(dir)
    private val file = dir.resolve("sessions/aaaaaaaaaaaa/usage.json")

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun concurrentUpdatesAndRestartKeepOneRunningTotal() {
        val perTurn = TokenUsage(100, 25, 50, 8, 3)
        runBlocking {
            repeat(10) {
                launch(Dispatchers.IO) {
                    FileUsageStore(files).add(key, perTurn)
                }
            }
        }
        val restarted = FileUsageStore(files)
        restarted.add("b".repeat(64), perTurn)
        restarted.add(key, TokenUsage(3000000000L, 0))
        val total = Json.decodeFromString<TokenUsage>(Files.readString(file))
        assertEquals(TokenUsage(3000001000L, 250, 500, 80, 30), total)
    }

    @Test
    fun importsOldTotalsOnceAndRejectsSessionPrefixCollisions() {
        val legacy = files.legacyUsage(key)
        Files.createDirectories(legacy.parent)
        Files.writeString(legacy, Json.encodeToString(TokenUsage(50, 25)))
        val store = FileUsageStore(files)
        repeat(2) { store.add(key, TokenUsage(1, 2)) }
        store.add("a".repeat(12) + "b".repeat(52), TokenUsage(90, 90))
        assertEquals(TokenUsage(52, 29), Json.decodeFromString<TokenUsage>(Files.readString(file)))
    }

    @Test
    fun corruptTotalsArePreservedAndWriteFailuresDoNotBreakResponses() {
        Files.createDirectories(file.parent)
        Files.writeString(file, "{")
        FileUsageStore(files).add(key, TokenUsage(5, 1))
        assertEquals("{", Files.readString(file))
        FileUsageStore(SessionFiles(file)).add(key, TokenUsage(5, 1))
    }
}
