package skillbench.proxy.domain

internal fun interface CodexBackend {
    suspend fun complete(request: CompletionRequest, effort: String?): CompletionResult
}

internal class CodexFailure(
    message: String,
    val timeout: Boolean = false,
    val exitCode: Int? = null,
    val inputTooLarge: Boolean = false,
    val rpcCode: Int? = null,
) : RuntimeException(message)
