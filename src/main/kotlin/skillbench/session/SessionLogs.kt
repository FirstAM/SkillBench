package skillbench.session

import java.io.File

// Logs of a single run session, split by role into separate files.
class SessionLogs(dir: File) {
    private val executorFile = File(dir, "executor.log")
    private val orchestratorFile = File(dir, "orchestrator.log")
    private val judgeFile = File(dir, "judge.log")
    private val allFiles = listOf(executorFile, orchestratorFile, judgeFile)

    val dirPath: String = dir.path

    init {
        dir.mkdirs()
    }

    fun executor(message: String) = append(executorFile, message)

    fun orchestrator(message: String) = append(orchestratorFile, message)

    fun judge(message: String) = append(judgeFile, message)

    // Large banner in ALL three files — an explicit iteration boundary (e.g. an autotune round).
    fun iteration(title: String) {
        val banner = buildString {
            appendLine()
            appendLine("#".repeat(76))
            appendLine("###  $title")
            appendLine("#".repeat(76))
            appendLine()
        }
        allFiles.forEach { it.appendText(banner) }
    }

    private fun append(file: File, message: String) {
        file.appendText("=".repeat(76) + "\n" + message.trimEnd() + "\n\n")
    }
}
