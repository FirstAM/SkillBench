package skillbench.dataset

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class CaseKey {
    @SerialName("positive") POSITIVE,
    @SerialName("negative") NEGATIVE,
}

// A single check for the judge: text + check type (spec — compliance with requirements;
// the dataset author may introduce their own types, the judge sees them as a label before the text).
// The JSON format is strictly object-based: {"text": ..., "type": ...}.
@Serializable
data class Assertion(
    val text: String,
    val type: String = "spec",
) {
    fun render(): String = "[$type] $text"
}

// A case input file (e.g. a baseline class for generating a test).
// path — path relative to the run directory (or absolute); name — the file name
// in the prompt, by default taken from path.
@Serializable
data class CaseFile(
    val path: String,
    val name: String? = null,
) {
    fun displayName(): String = name ?: path.substringAfterLast('/')
}

@Serializable
data class EvalCase(
    val id: Int,
    val title: String? = null,
    val key: CaseKey,
    val prompt: String,
    @SerialName("expected_output") val expectedOutput: String? = null,
    val assertions: List<Assertion> = emptyList(),
    @SerialName("fail_if") val failIf: List<Assertion> = emptyList(),
    val files: List<CaseFile> = emptyList(),
)

@Serializable
data class Dataset(
    @SerialName("skill_name") val skillName: String,
    @SerialName("min_passing_score") val minPassingScore: Int = 95,
    @SerialName("global_assertions") val globalAssertions: List<Assertion> = emptyList(),
    val evals: List<EvalCase>,
)
