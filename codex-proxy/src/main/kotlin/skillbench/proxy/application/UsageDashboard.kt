package skillbench.proxy.application

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import skillbench.proxy.domain.*
import java.io.IOException
import java.time.Clock
import kotlin.math.roundToInt

@Serializable
internal data class UsageEntry(
    val timestamp: Long,
    val harness: String?,
    val session: String?,
    val model: String,
    val tokens: TokenUsage,
    val before: WeeklyLimit?,
    val after: WeeklyLimit?,
)

internal interface UsageHistory {
    fun append(entry: UsageEntry)
    fun read(since: Long, until: Long): Sequence<UsageEntry>
}

@Serializable
internal data class UsageRow(
    val day: Int,
    val harness: String?,
    val session: String?,
    val model: String,
    val tokens: TokenUsage,
    val requests: Int,
    val measured: Int,
    val estimatedPercent: Double?,
)

@Serializable
internal data class ProxyQuota(val estimatedPercent: Int?, val resetsAt: Long)

@Serializable
internal data class UsageSummary(
    val updatedAt: Long,
    val since: Long,
    val limit: ProxyQuota?,
    val rows: List<UsageRow>,
)

internal class UsageDashboard(
    private val source: LimitSource,
    private val history: UsageHistory,
    private val clock: Clock = Clock.systemUTC(),
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val polling = Mutex()
    private var latest: Sample? = null

    private data class Sample(val started: Long, val finished: Long, val limit: WeeklyLimit?)

    // Concurrent callers can share a read started after their request for a sample.
    private suspend fun sample(): Sample {
        val requested = clock.millis()
        return polling.withLock {
            latest?.takeIf { it.started >= requested }?.let {
                return@withLock it
            }
            val started = clock.millis()
            val limit = try {
                source.weeklyLimit()
            } catch (_: CodexFailure) {
                null
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            val finished = clock.millis()
            val current = limit?.takeIf { finished / 1000 in it.startsAt until it.resetsAt }
            Sample(started, finished, current).also { latest = it }
        }
    }

    fun track(backend: CodexBackend) = CodexBackend { request, effort ->
        // Sampling never waits on the generation path. A late baseline cannot explain a short turn.
        val before = scope.async { sample() }
        val answer = backend.complete(request, effort)
        val usage = answer.usage
        if (usage != null) {
            val end = clock.millis()
            val harness = request.conversation?.harness
            val session = request.conversation?.context?.sessionId
            val model = request.model
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var baseline: WeeklyLimit? = null
                var after: WeeklyLimit? = null
                try {
                    // Register the final write before returning, then move sampling to the IO dispatcher.
                    yield()
                    baseline = before.await().takeIf { it.finished <= end }?.limit
                    if (baseline != null) {
                        after = sample().limit
                    }
                } finally {
                    history.append(UsageEntry(end / 1000, harness, session, model, usage, baseline, after))
                }
            }
        }
        answer
    }

    suspend fun summary(): UsageSummary = withContext(Dispatchers.IO) {
        val limit = sample().limit
        val now = clock.instant().epochSecond
        val since = limit?.startsAt ?: now - 7 * 86400
        val rows = UsageBreakdown.group(history.read(since, now), since, limit)
        val quota = limit?.let {
            // Each whole counter step can be split fractionally across several rows.
            val share = rows.sumOf { row -> row.estimatedPercent ?: 0.0 }.roundToInt()
            ProxyQuota(share.takeIf { percent -> percent > 0 }, it.resetsAt)
        }
        UsageSummary(now, since, quota, rows)
    }

    override fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
    }
}
