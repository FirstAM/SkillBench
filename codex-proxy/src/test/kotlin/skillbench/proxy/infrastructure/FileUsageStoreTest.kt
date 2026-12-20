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
    private val file = dir.resolve("$key.json")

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
                    FileUsageStore(dir).add(key, perTurn)
                }
            }
        }
        val restarted = FileUsageStore(dir)
        restarted.add("b".repeat(64), perTurn)
        restarted.add(key, TokenUsage(3000000000L, 0))
        val total = Json.decodeFromString<TokenUsage>(Files.readString(file))
        assertEquals(TokenUsage(3000001000L, 250, 500, 80, 30), total)
    }

    @Test
    fun corruptTotalsArePreservedAndWriteFailuresDoNotBreakResponses() {
        Files.writeString(file, "{")
        FileUsageStore(dir).add(key, TokenUsage(5, 1))
        assertEquals("{", Files.readString(file))
        FileUsageStore(file).add(key, TokenUsage(5, 1))
    }
}
