package skillbench.proxy.api

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import skillbench.proxy.api.anthropic.AnthropicRequest
import skillbench.proxy.application.UsageDashboard
import skillbench.proxy.application.UsageEntry
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.*
import skillbench.proxy.infrastructure.FileUsageHistory
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class UsageDashboardTest {
    private val directory = Files.createTempDirectory("proxy-history")
    private val history = FileUsageHistory(directory)
    private val week = WeeklyLimit(42, Instant.now().epochSecond + 60_000)
    private val usage = TokenUsage(100, 15, 20, 8)

    @AfterTest
    fun cleanup() {
        directory.toFile().deleteRecursively()
    }

    @Test
    fun demoIsIndependentOfCodexAndLiveDataSurvivesRestart() = testApplication {
        var reads = 0
        val source = LimitSource { reads++; week }
        val now = Instant.now().epochSecond
        val entry = UsageEntry(now, "Pi", "test", "demo", usage, week.copy(usedPercent = 40), week)
        history.append(entry.copy(timestamp = week.startsAt - 1))
        history.append(entry)
        UsageDashboard(source, FileUsageHistory(directory)).use { dashboard ->
            application { codexModule(ApiContract.OPENAI, usage = dashboard) { error("No generation expected") } }
            for (path in listOf("/usage", "/usage/demo", "/usage/app.js", "/usage/style.css", "/usage/demo.json")) {
                assertEquals(HttpStatusCode.OK, client.get(path).status)
            }
            assertEquals(0, reads)
            val snapshot = Json.parseToJsonElement(client.get("/usage/data").bodyAsText()).jsonObject
            assertEquals(1, reads)
            val quota = snapshot.getValue("limit").jsonObject
            assertEquals(2, quota.getValue("estimatedPercent").jsonPrimitive.int)
            assertFalse("usedPercent" in quota)
            assertEquals(week.resetsAt, quota.getValue("resetsAt").jsonPrimitive.long)
            val row = snapshot.getValue("rows").jsonArray.single().jsonObject
            assertEquals(2.0, row.getValue("estimatedPercent").jsonPrimitive.double)
            assertEquals(1, row.getValue("requests").jsonPrimitive.int)
        }
    }

    @Test
    fun recordsAnonymizedRequestDataAndMeasuresTheChange() = runBlocking {
        var reads = 0
        val ready = CompletableDeferred<Unit>()
        val source = LimitSource {
            val result = week.copy(usedPercent = if (reads++ == 0) 40 else 42)
            ready.complete(Unit)
            result
        }
        UsageDashboard(source, history).use { dashboard ->
            val api = wireJson.decodeFromString<AnthropicRequest>(
                """{"model":"demo","messages":[{"role":"user","content":"secret-input"}]}""",
            )
            val request = api.prepare("X-Claude-Code-Session-Id:secret-id").completion
            val metered = dashboard.track { _, _ ->
                ready.await()
                delay(20)
                CompletionResult("secret-answer", usage = usage)
            }
            metered.complete(request, null)
            withTimeout(3000) {
                while (history.read(week.startsAt, week.resetsAt).none()) {
                    delay(5)
                }
            }
            val row = dashboard.summary().rows.single()
            assertEquals("Claude Code", row.harness)
            assertEquals(12, row.session!!.length)
            assertEquals(2.0, row.estimatedPercent)
            assertFalse(directory.toFile().listFiles()!!.any { "secret" in it.readText() })
        }
    }

    @Test
    fun noCounterChangeDoesNotAttributeAccountUsageToTheProxy() = runBlocking {
        val now = Instant.now().epochSecond
        history.append(UsageEntry(now, "Pi", "test", "demo", usage, week, week))
        UsageDashboard(LimitSource { week }, history).use { dashboard ->
            val summary = dashboard.summary()
            assertNull(assertNotNull(summary.limit).estimatedPercent)
            assertEquals(usage, summary.rows.single().tokens)
            assertEquals(1, summary.rows.single().measured)
        }
    }

    @Test
    fun unavailableLimitFallsBackToSevenDaysOfProxyTokens() = runBlocking {
        val clock = Clock.fixed(Instant.ofEpochSecond(1_000_000), ZoneOffset.UTC)
        val unavailable = LimitSource { throw CodexFailure("offline") }
        val entry = UsageEntry(1_000_000, null, null, "model", usage, null, null)
        history.append(entry)
        history.append(entry.copy(timestamp = 1_000_001))
        UsageDashboard(unavailable, history, clock).use { dashboard ->
            val summary = dashboard.summary()
            assertNull(summary.limit)
            assertEquals(1_000_000L - 604800, summary.since)
            assertEquals(usage, summary.rows.single().tokens)
        }
    }
}
