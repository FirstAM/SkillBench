package skillbench.proxy.config

import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

internal enum class ApiContract { ANTHROPIC, OPENAI }

internal class ProxyOptions(
    args: Array<String>,
    timeoutSeconds: String = System.getenv("CODEX_PROXY_TIMEOUT_SECONDS") ?: "300",
) {
    val timeout = timeoutSeconds.toIntOrNull()?.takeIf { it > 0 }?.seconds
        ?: throw IllegalArgumentException("CODEX_PROXY_TIMEOUT_SECONDS must be a positive integer")
    val isolatedHome = "--isolated-home" in args
    private val interactive = "--interactive" in args
    private val backends = listOf("app-server", "exec")
    private val levels = listOf("default", "low", "medium", "high", "xhigh", "max", "ultra", "persistent")
    val contract: ApiContract
    val backend: String
    @Volatile
    private var level: String
    val effort: String? get() = level.takeUnless { it == "default" }

    init {
        val protocols = ApiContract.entries.map { it.name.lowercase() }
        val selected = args.map { it.lowercase() }.filter { it in protocols || it == "both" }
        require(selected.size <= 1 && "both" !in selected) { "Choose one API contract: anthropic or openai" }
        val protocol = choose("API", protocols, selected.singleOrNull() ?: "anthropic")
        contract = ApiContract.valueOf(protocol.uppercase())

        val mode = args.firstOrNull { it in backends } ?: System.getenv("CODEX_PROXY_BACKEND") ?: "app-server"
        val reasoning = args.firstOrNull { it.startsWith("--reasoning=") }?.substringAfter('=')
            ?: System.getenv("CODEX_PROXY_REASONING") ?: "default"
        backend = choose("Backend", backends, mode)
        level = choose("Reasoning effort", levels, reasoning)
    }

    private fun choose(label: String, choices: List<String>, default: String): String {
        require(default in choices) { "$label must be one of $choices" }
        if (!interactive) {
            return default
        }
        while (true) {
            println("$label $choices (Enter = $default)")
            val value = readlnOrNull()?.trim().orEmpty().ifEmpty { default }
            if (value in choices) {
                return value
            }
        }
    }

    fun listen() {
        if (interactive) {
            thread(name = "proxy-console", isDaemon = true) {
                println("Commands: /status, /reasoning <level>")
                while (true) {
                    val command = readlnOrNull()?.trim()
                        ?: break
                    val value = command.removePrefix("/reasoning ").trim()
                    when {
                        command == "/status" -> println("api=${contract.name.lowercase()} backend=$backend reasoning=$level")
                        command.startsWith("/reasoning ") && value in levels -> {
                            level = value
                            println("reasoning=$level")
                        }
                        else -> println("Use /status or /reasoning $levels")
                    }
                }
            }
        }
    }
}
