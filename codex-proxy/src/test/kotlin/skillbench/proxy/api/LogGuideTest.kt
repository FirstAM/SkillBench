package skillbench.proxy.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogGuideTest {
    @Test
    fun keepsTheSameFieldsWhenSwitchingToOneColumn() {
        val narrow = logGuide(40)
        assertTrue('│' !in narrow)
        assertTrue(narrow.lines().all { it.length <= 40 })
        for (columns in listOf(80, 90, 120)) {
            val wide = logGuide(columns)
            val split = wide.lines().filter { '│' in it }
            assertTrue(split.isNotEmpty())
            assertTrue(split.all { it.count { c -> c == '│' } == 1 })
            assertEquals(1, split.map { it.indexOf('│') }.distinct().size)
            assertTrue(wide.lines().all { it.length <= columns })
            assertEquals(fields(narrow), fields(wide))
        }
    }

    private fun fields(guide: String) = guide.lines()
        .filterNot { it.startsWith("─") }
        .flatMap { row -> row.split(" │ ").map { it.trimEnd() } }
}
