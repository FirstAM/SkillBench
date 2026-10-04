package skillbench.session

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File

private val logger = KotlinLogging.logger {}

// Cleans up artifacts of previous runs (logs, reports) before a local debug run.
class WorkspaceCleaner(
    private val dirs: List<File> = listOf(File("logs"), File("result")),
) {
    fun clean() {
        dirs.filter { it.exists() }.forEach { dir ->
            dir.deleteRecursively()
            logger.info { "[debug] cleaned ${dir.path}" }
        }
    }
}
