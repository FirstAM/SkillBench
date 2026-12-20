package skillbench.proxy

import io.ktor.server.application.ApplicationStopping
import skillbench.proxy.api.codexModule
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.application.UsageDashboard
import skillbench.proxy.config.ProxyOptions
import skillbench.proxy.config.resolveCodexBinary
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.FileUsageStore
import skillbench.proxy.infrastructure.FileUsageHistory
import skillbench.proxy.infrastructure.appserver.AppServerBackend
import skillbench.proxy.infrastructure.exec.ExecBackend

fun main(args: Array<String>) {
    val options = ProxyOptions(args)
    val host = System.getenv("CODEX_PROXY_HOST") ?: "0.0.0.0"
    val binary = resolveCodexBinary()

    startServer(args, "CODEX_PROXY_PORT", 8091, host) {
        environment.log.info("[proxy] Codex CLI: $binary")
        environment.log.info("[proxy] backend=${options.backend} timeout=${options.timeout} reasoning=${options.effort ?: "default"}")

        val store = FileSessionStore()
        val usageStore = FileUsageStore()
        val server = AppServerBackend(binary, store, usageStore = usageStore)
        val usage = UsageDashboard(server, FileUsageHistory())
        monitor.subscribe(ApplicationStopping) {
            usage.close()
            server.close()
        }
        val backend: CodexBackend = when (options.backend) {
            "app-server" -> server
            "exec" -> ExecBackend(binary, usageStore = usageStore)
            else -> error("Unknown backend: ${options.backend}")
        }
        val complete = CompleteRequest(usage.track(backend), options.timeout) { options.effort }
        codexModule(options.contract, server, usage, complete::execute)
        options.listen()
    }
}
