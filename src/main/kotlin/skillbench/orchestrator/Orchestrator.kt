package skillbench.orchestrator

import kotlinx.serialization.json.JsonObject

interface Orchestrator {
    // schema — JSON Schema of the expected reply: API clients enforce it natively (structured
    // output), agent clients append it to the prompt. Null — free-form text.
    fun complete(prompt: String, schema: JsonObject? = null): String
}

// Fallback for clients without native structured output: the schema goes into the prompt.
internal fun withSchemaInstruction(prompt: String, schema: JsonObject?): String =
    if (schema == null) prompt
    else "$prompt\n\nВерни ТОЛЬКО один валидный JSON-объект по этой JSON Schema, без markdown и текста вокруг:\n$schema"
