package skillbench.proxy.domain

internal data class CompletionRequest(
    val model: String,
    val prompt: String,
    val allowedTools: List<String> = emptyList(),
    val toolRequired: Boolean = false,
    val conversation: Conversation? = null,
    val developerInstructions: String? = null,
    val observer: TurnObserver? = null,
    val attachments: Attachments = Attachments(),
) {
    val threadConfig: ThreadConfig get() = ThreadConfig(model, developerInstructions)

    init {
        require(model.isNotBlank() && !model.startsWith("-") && model.none { it.isWhitespace() }) { "Invalid model" }
        require(!toolRequired || allowedTools.isNotEmpty()) { "Requested tool is unavailable" }
    }
}

internal data class ThreadConfig(
    val model: String,
    val developerInstructions: String?,
    val name: String? = null,
)
