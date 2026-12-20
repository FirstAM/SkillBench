package skillbench.proxy.infrastructure.appserver

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import skillbench.proxy.domain.WeeklyLimit
import kotlin.test.*

class WeeklyLimitTest {
    private val week = """{"usedPercent":35,"windowDurationMins":10080,"resetsAt":987654}"""
    private val short = """{"usedPercent":92,"windowDurationMins":300,"resetsAt":987600}"""
    private fun read(raw: String) = AppServerProtocol.weeklyLimit(Json.parseToJsonElement(raw).jsonObject)

    @Test
    fun selectsTheCodexWeekByDurationInEitherSlot() {
        val expected = WeeklyLimit(35, 987654)
        assertEquals(expected, read("""{"rateLimits":{"primary":$week}}"""))
        assertEquals(expected, read("""{"rateLimits":{"primary":$short,"secondary":$week}}"""))
        assertEquals(expected, read("""{"rateLimitsByLimitId":{"codex":{"secondary":$week}}}"""))
        assertNull(read("""{"rateLimits":{"primary":$short}}"""))
        assertNull(read("""{"rateLimits":{"limitId":"different","primary":$week}}"""))
        assertNull(read("""{"rateLimits":{"primary":{"usedPercent":30,"windowDurationMins":10080}}}"""))
    }
}
