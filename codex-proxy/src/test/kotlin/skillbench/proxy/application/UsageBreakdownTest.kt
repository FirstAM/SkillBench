package skillbench.proxy.application

import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.WeeklyLimit
import kotlin.test.*

class UsageBreakdownTest {
    private val current = WeeklyLimit(63, 1_000_000)
    private fun entry(session: String?, total: Long, before: Int, after: Int) = UsageEntry(
        current.startsAt + 2 * 86400, "Claude Code", session, "demo", TokenUsage(total, 0),
        current.copy(usedPercent = before), current.copy(usedPercent = after),
    )

    @Test
    fun splitsEachSharedCounterStepOnceAcrossSessionsAndModels() {
        val entries = sequenceOf(
            entry("a", 100, 60, 62),
            entry("b", 300, 61, 63).copy(model = "other"),
            entry("b", 20, 63, 63).copy(model = "other"),
        )
        val rows = UsageBreakdown.group(entries, current.startsAt, current)
        assertEquals(2, rows.size)
        val a = rows.single { it.session == "a" }
        val b = rows.single { it.session == "b" }
        assertEquals(1.25, a.estimatedPercent)
        assertEquals(1.75, b.estimatedPercent)
        assertEquals(2, a.day)
        assertEquals(2, b.requests)
        assertEquals(2, b.measured)
        assertEquals(320, b.tokens.totalTokens)
    }

    @Test
    fun keepsTokensWithoutAssigningUnrelatedOrResetPercentages() {
        val e = entry(null, 10, 58, 60)
        val entries = sequenceOf(
            e.copy(before = null), e.copy(after = null),
            e.copy(before = WeeklyLimit(57, current.resetsAt - 604800)),
            entry(null, 10, 63, 60), entry(null, 10, 63, 64),
            entry(null, 10, 61, 61),
        )
        val row = UsageBreakdown.group(entries, current.startsAt, current).single()
        assertEquals(60, row.tokens.totalTokens)
        assertEquals(1, row.measured)
        assertNull(row.estimatedPercent)
        assertNull(UsageBreakdown.group(sequenceOf(e), current.startsAt, null).single().estimatedPercent)
    }
}
