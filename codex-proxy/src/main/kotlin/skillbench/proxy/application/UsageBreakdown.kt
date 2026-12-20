package skillbench.proxy.application

import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.WeeklyLimit

internal object UsageBreakdown {
    private data class Key(val day: Int, val harness: String?, val session: String?, val model: String)

    private class Group {
        var tokens = TokenUsage(0, 0)
        var requests = 0
        var measured = 0
        var estimate = 0.0
    }

    fun group(entries: Sequence<UsageEntry>, since: Long, limit: WeeklyLimit?): List<UsageRow> {
        val groups = mutableMapOf<Key, Group>()
        // A counter step can be observed by several concurrent turns, even in separate proxy processes.
        val steps = Array(101) { mutableMapOf<Group, Long>() }
        for (entry in entries) {
            val day = ((entry.timestamp - since) / 86400).toInt().coerceIn(0, 6)
            val key = Key(day, entry.harness, entry.session, entry.model)
            val group = groups.getOrPut(key) { Group() }
            group.tokens += entry.tokens
            group.requests++
            val before = entry.before
                ?: continue
            val after = entry.after
                ?: continue
            if (limit == null || before.resetsAt != limit.resetsAt || after.resetsAt != limit.resetsAt ||
                before.usedPercent !in 0..after.usedPercent || after.usedPercent > limit.usedPercent
            ) {
                continue
            }
            group.measured++
            for (step in before.usedPercent + 1..after.usedPercent) {
                steps[step].merge(group, entry.tokens.totalTokens.coerceAtLeast(1), Long::plus)
            }
        }
        for (step in steps) {
            val total = step.values.sum().toDouble()
            for ((group, weight) in step) {
                group.estimate += weight / total
            }
        }
        return groups.map { (key, group) ->
            UsageRow(key.day, key.harness, key.session, key.model, group.tokens, group.requests, group.measured,
                group.estimate.takeIf { it > 0 })
        }.sortedByDescending { it.tokens.totalTokens }
    }
}
