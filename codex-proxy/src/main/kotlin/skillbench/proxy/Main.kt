package skillbench.proxy

import io.ktor.server.application.ApplicationStopping
import skillbench.proxy.api.codexModule
import skillbench.proxy.api.logGuide
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.application.UsageDashboard
import skillbench.proxy.config.ProxyOptions
import skillbench.proxy.config.resolveCodexBinary
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.FileUsageStore
import skillbench.proxy.infrastructure.FileUsageHistory
import skillbench.proxy.infrastructure.SessionFiles
import skillbench.proxy.infrastructure.appserver.AppServerBackend
import skillbench.proxy.infrastructure.exec.ExecBackend
import java.nio.file.Path

fun main(args: Array<String>) {
    val options = ProxyOptions(args)
    val host = System.getenv("CODEX_PROXY_HOST") ?: "0.0.0.0"
    val binary = resolveCodexBinary()
    val home = if (options.isolatedHome) Path.of(".codex-proxy", "home") else null
    val codex = CodexCli(binary, home)

    startServer(args, "CODEX_PROXY_PORT", 8091, host) {
        environment.log.info("[proxy] Codex CLI: $binary")
        environment.log.info("[proxy] CODEX_HOME=${codex.home ?: "~/.codex"} isolated=${options.isolatedHome}")
        environment.log.info("[proxy] backend=${options.backend} timeout=${options.timeout} reasoning=${options.effort ?: "default"}")

        val files = SessionFiles()
        val store = FileSessionStore(files)
        val usageStore = FileUsageStore(files)
        val server = AppServerBackend(codex, store, usageStore = usageStore)
        val usage = UsageDashboard(server, FileUsageHistory())
        monitor.subscribe(ApplicationStopping) {
            usage.close()
            server.close()
        }
        val backend: CodexBackend = when (options.backend) {
            "app-server" -> server
            "exec" -> ExecBackend(codex, usageStore = usageStore)
            else -> error("Unknown backend: ${options.backend}")
        }
        val complete = CompleteRequest(usage.track(backend), options.timeout) { options.effort }
        codexModule(
            options.contract, server, usage,
            separateAttachments = options.backend == "app-server",
            complete = complete::execute,
        )
        environment.log.info(logGuide(terminalColumns()))
        options.listen()
    }
}

private fun terminalColumns(): Int {
    val columns = System.getenv("COLUMNS")?.toIntOrNull()
    if (columns != null && columns > 0) {
        return columns
    }
    if (System.console() == null) {
        return 80
    }
    return try {
        val size = ProcessBuilder("stty", "size")
            .redirectInput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val line = size.inputReader().use { it.readLine() }
        line?.substringAfterLast(' ')?.toIntOrNull()?.takeIf { it > 0 } ?: 80
    } catch (_: java.io.IOException) {
        80
    }
}
