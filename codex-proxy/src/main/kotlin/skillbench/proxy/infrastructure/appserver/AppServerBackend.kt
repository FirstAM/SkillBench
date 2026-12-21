package skillbench.proxy.infrastructure.appserver

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import skillbench.proxy.application.SessionStore
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.application.UsageStore
import skillbench.proxy.domain.AvailableModel
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.LimitSource
import skillbench.proxy.domain.ModelCatalog
import skillbench.proxy.domain.WeeklyLimit
import kotlin.time.Duration.Companion.milliseconds

internal class AppServerBackend(
    private val codex: CodexCli,
    private val store: SessionStore,
    private val usageStore: UsageStore = UsageStore { _, _ -> },
) : CodexBackend, ModelCatalog, LimitSource, AutoCloseable {
    private var connection: AppServerClient? = null
    private var closed = false

    override suspend fun complete(request: CompletionRequest, effort: String?): CompletionResult =
        withContext(Dispatchers.IO) {
            connected().complete(request, effort)
        }

    override suspend fun weeklyLimit(): WeeklyLimit? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(4000L.milliseconds) { connected().weeklyLimit() }
    }

    override suspend fun listModels(): List<AvailableModel> = withContext(Dispatchers.IO) {
        // Skillbench waits up to five seconds for its model availability check.
        withTimeoutOrNull(4000L.milliseconds) { connected().listModels() }
            ?: throw CodexFailure("Codex model list timed out", timeout = true)
    }

    @Synchronized
    private fun connected(): AppServerClient {
        if (closed) {
            throw CodexFailure("Codex app-server is stopping")
        }
        val current = connection
        if (current != null && current.running) {
            return current
        }
        current?.close()
        return AppServerClient(codex, store, usageStore).also { connection = it }
    }

    @Synchronized
    override fun close() {
        closed = true
        connection?.close()
        connection = null
    }
}
