package skillbench.judge

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import skillbench.dataset.Assertion
import skillbench.dataset.EvalCase
import skillbench.dataset.renderFilesSection
import skillbench.model.RunResult

// Reminder for the retry attempt when the judge returned invalid JSON.
internal const val JUDGE_JSON_RETRY_REMINDER =
    "ВАЖНО: верни СТРОГО один валидный JSON-объект без текста вокруг и без markdown."

// JSON Schema of the verdict (structured output). The reply shape lives here, not in the prompt:
// API orchestrators enforce it server-side, agent ones append it to the prompt.
internal val JUDGE_VERDICT_SCHEMA: JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        putJsonObject("score") {
            put("type", "integer")
            put("minimum", 0)
            put("maximum", 100)
            put("description", "Балл 0..100; при провале гейта (error != null) всегда 0")
        }
        putJsonObject("error") {
            putJsonArray("type") { add("string"); add("null") }
            put("description", "null, если гейты (fail_if/global) пройдены; иначе короткая причина провала")
        }
        putJsonObject("reasoning") {
            put("type", "string")
            put("description", "Короткое обоснование оценки по фактам из ответа")
        }
    }
    putJsonArray("required") { add("score"); add("error"); add("reasoning") }
    put("additionalProperties", false)
}

// Judge prompt for a single case: the full judge instructions + case data + the skill's answer.
// The instructions are inlined (rather than passed as a file path) so the prompt is self-contained
// for any orchestrator — including direct API calls without file tools.
internal fun judgePrompt(
    judgeInstructions: String,
    case: EvalCase,
    result: RunResult,
    globalAssertions: List<Assertion>,
): String = buildString {
    appendLine("Ты — судья. Инструкции и формат вывода:")
    appendLine()
    appendLine(judgeInstructions.trim())
    appendLine()
    appendLine("## Кейс")
    appendLine("prompt: ${case.prompt}")
    case.renderFilesSection()?.let {
        appendLine()
        appendLine("## Файлы кейса (вход исполнителя)")
        appendLine(it)
        appendLine()
    }
    case.expectedOutput?.let { appendLine("expected_output: $it") }
    if (case.assertions.isNotEmpty()) appendLine("assertions: ${case.assertions.joinToString(" | ") { it.render() }}")
    if (case.failIf.isNotEmpty()) appendLine("fail_if: ${case.failIf.joinToString(" | ") { it.render() }}")
    if (globalAssertions.isNotEmpty()) appendLine("global: ${globalAssertions.joinToString(" | ") { it.render() }}")
    appendLine()
    appendLine("## Ответ скилла")
    appendLine(result.finalText)
}
