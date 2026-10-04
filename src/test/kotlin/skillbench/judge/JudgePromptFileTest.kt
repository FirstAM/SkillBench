package skillbench.judge

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JudgePromptFileTest {

    @Test
    fun materializesBundledPromptToTempFileWhenNoExplicitPath() {
        val path = JudgePromptFile.resolve(null)
        val file = File(path)
        assertTrue(file.isFile, "встроенный промпт должен материализоваться в файл")
        assertTrue(file.readText().isNotBlank(), "встроенный промпт не должен быть пустым")
    }

    @Test
    fun usesExplicitPathWhenFileExists() {
        val explicit = File.createTempFile("judge-explicit", ".md").apply { writeText("rubric") }
        assertEquals(explicit.absolutePath, JudgePromptFile.resolve(explicit.absolutePath))
    }

    @Test
    fun fallsBackToBundledWhenExplicitPathMissing() {
        val path = JudgePromptFile.resolve("/no/such/judge.md")
        assertTrue(File(path).isFile)
    }
}
