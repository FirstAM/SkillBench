package skillbench.proxy.config

import java.io.File

internal fun resolveCodexBinary(
    configured: String? = System.getenv("CODEX_BIN"),
    isMac: Boolean = System.getProperty("os.name").startsWith("Mac", ignoreCase = true),
    bundled: File = File("/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex"),
): String {
    if (!configured.isNullOrBlank()) {
        return configured
    }
    if (isMac && bundled.isFile && bundled.canExecute()) {
        return bundled.absolutePath
    }
    return "codex"
}
