package skillbench.proxy

import io.ktor.server.application.ApplicationStopping
import skillbench.proxy.api.codexModule
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.config.ProxyOptions
import skillbench.proxy.config.resolveCodexBinary
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.ModelCatalog
import skillbench.proxy.infrastructure.FileSessionStore
import skillbench.proxy.infrastructure.FileUsageStore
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
        val backend: CodexBackend = when (options.backend) {
            "app-server" -> AppServerBackend(binary, store, usageStore = usageStore).also { server ->
                monitor.subscribe(ApplicationStopping) { server.close() }
            }
            "exec" -> ExecBackend(binary, usageStore = usageStore)
            else -> error("Unknown backend: ${options.backend}")
        }
        val complete = CompleteRequest(backend, options.timeout) { options.effort }
        val catalog = backend as? ModelCatalog ?: ModelCatalog {
            // exec has no model discovery command. Only run app-server for the lookup.
            AppServerBackend(binary, store).use { it.listModels() }
        }
        codexModule(options.contract, catalog, complete::execute)
        options.listen()
    }
}
