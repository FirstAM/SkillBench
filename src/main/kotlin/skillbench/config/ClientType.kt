package skillbench.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ClientType {
    @SerialName("opencode") OPENCODE,
    @SerialName("claude-code") CLAUDE_CODE,
    // pi coding agent (https://github.com/badlogic/pi-mono) — harness only.
    @SerialName("pi") PI,
    // Cursor CLI (cursor-agent) — harness only; models are served by Cursor's backend
    // (no base_url), auth via CURSOR_API_KEY or a pre-authenticated ~/.cursor.
    @SerialName("cursor") CURSOR,
    // Direct calls to the Anthropic Messages API — for the orchestrator/judge (not for harnesses).
    @SerialName("anthropic-api") ANTHROPIC_API,
    // OpenAI-compatible Chat Completions API (OpenAI, llama-server, gateways) — also orchestrator only.
    @SerialName("openai-api") OPENAI_API,
}
