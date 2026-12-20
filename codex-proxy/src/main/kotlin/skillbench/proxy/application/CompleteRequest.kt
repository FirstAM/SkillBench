package skillbench.proxy.application

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import kotlin.time.Duration

internal class CompleteRequest(
    private val backend: CodexBackend,
    private val timeout: Duration,
    private val reasoningEffort: () -> String?,
) {
    private val slots = Semaphore(4)

    suspend fun execute(request: CompletionRequest): CompletionResult {
        return withTimeoutOrNull(timeout) {
            slots.withPermit { backend.complete(request, reasoningEffort()) }
        } ?: throw CodexFailure("Codex request timed out after $timeout", timeout = true)
    }
}
