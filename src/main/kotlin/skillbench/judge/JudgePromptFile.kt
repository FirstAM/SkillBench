package skillbench.judge

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.error.ConfigError
import java.io.File

private val logger = KotlinLogging.logger {}

object JudgePromptFile {
    private const val BUNDLED_RESOURCE = "/judge.md"

    // Path to the judge prompt file that the orchestrator will receive:
    //  - if an explicit path is given and the file exists — use it;
    //  - otherwise write the bundled prompt to a temporary file and return its path.
    fun resolve(explicitPath: String?): String {
        if (explicitPath != null) {
            val file = File(explicitPath)
            if (file.isFile) return file.absolutePath
            logger.warn { "judge prompt not found at '$explicitPath' — using the bundled one" }
        }
        return materializeBundled()
    }

    private fun materializeBundled(): String {
        val content = javaClass.getResource(BUNDLED_RESOURCE)?.readText()
            ?: throw ConfigError("встроенный промпт судьи отсутствует в ресурсах ($BUNDLED_RESOURCE)")
        val tempFile = File.createTempFile("judge-prompt", ".md").apply { deleteOnExit() }
        tempFile.writeText(content)
        return tempFile.absolutePath
    }
}
