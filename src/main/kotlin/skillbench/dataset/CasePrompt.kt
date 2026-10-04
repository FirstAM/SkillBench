package skillbench.dataset

import java.io.File

// Block with the contents of the case's attached files; null if there are no files.
// Used both in the executor prompt and the judge prompt, so both see the same input.
fun EvalCase.renderFilesSection(): String? {
    if (files.isEmpty()) return null
    return buildString {
        files.forEach { file ->
            appendLine("### Файл: ${file.displayName()}")
            appendLine("```")
            appendLine(File(file.path).readText().trimEnd())
            appendLine("```")
        }
    }.trimEnd()
}

// Full case input for the executor: prompt text + file contents.
fun EvalCase.renderInputPrompt(): String {
    val filesSection = renderFilesSection() ?: return prompt
    return "$prompt\n\n$filesSection"
}
