package skillbench.shell

import skillbench.error.ExecutorError
import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(val stdout: String, val stderr: String, val exitCode: Int)

// Multi-line command for logs: env overrides, then the binary (with subcommands), then one
// flag (with its value) per line — shell-style with backslash continuations, so the whole
// block can be copy-pasted into a terminal.
fun renderCommandBlock(cmd: List<String>, env: Map<String, String> = emptyMap(), maxArgLength: Int = 160): String {
    fun quote(arg: String): String {
        val flat = arg.replace("\n", "\\n")
        val short = if (flat.length > maxArgLength) flat.take(maxArgLength) + "…" else flat
        return if (' ' in short) "'$short'" else short
    }

    val headLines = mutableListOf<String>()
    env.forEach { (key, value) -> headLines.add("$key=$value") }

    var index = 1
    val binary = StringBuilder(quote(cmd.first()))
    while (index < cmd.size && !cmd[index].startsWith("-")) {
        binary.append(' ').append(quote(cmd[index]))
        index++
    }
    headLines.add(binary.toString())

    val argLines = mutableListOf<String>()
    while (index < cmd.size) {
        val arg = cmd[index]
        val hasValue = arg.startsWith("-") && index + 1 < cmd.size && !cmd[index + 1].startsWith("-")
        if (hasValue) {
            argLines.add("${quote(arg)} ${quote(cmd[index + 1])}")
            index += 2
        } else {
            argLines.add(quote(arg))
            index++
        }
    }

    return (headLines.map { "    $it" } + argLines.map { "      $it" }).joinToString(" \\\n")
}

interface ShellRunner {
    fun run(
        cmd: List<String>,
        cwd: File? = null,
        timeoutSeconds: Long = 300,
        env: Map<String, String> = emptyMap(),
    ): ShellResult
}

class ProcessShellRunner : ShellRunner {
    override fun run(
        cmd: List<String>,
        cwd: File?,
        timeoutSeconds: Long,
        env: Map<String, String>,
    ): ShellResult {
        val outFile = File.createTempFile("sb-out", ".log")
        val errFile = File.createTempFile("sb-err", ".log")
        try {
            val builder = ProcessBuilder(cmd)
                .directory(cwd)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectOutput(outFile)
                .redirectError(errFile)
            builder.environment().putAll(env)
            val process = builder.start()

            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw ExecutorError("command timed out after ${timeoutSeconds}s: ${cmd.firstOrNull()}")
            }

            return ShellResult(outFile.readText(), errFile.readText(), process.exitValue())
        } finally {
            outFile.delete()
            errFile.delete()
        }
    }
}
