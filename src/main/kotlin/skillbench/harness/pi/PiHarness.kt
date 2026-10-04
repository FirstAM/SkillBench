package skillbench.harness.pi

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.error.HarnessError
import skillbench.harness.AGENTS_SKILLS_DIR
import skillbench.harness.Harness
import skillbench.harness.findExecutable
import skillbench.model.RunResult
import skillbench.shell.ShellRunner
import java.io.File
import java.nio.file.Files

private val logger = KotlinLogging.logger {}

class PiHarness(
    private val config: HarnessConfig,
    shell: ShellRunner,
) : Harness {
    override val type: ClientType = ClientType.PI
    override val model: String get() = config.model

    private val bin: String = config.options.bin ?: "pi"

    private val executor = PiExecutor(
        model = config.model,
        shell = shell,
        bin = bin,
        timeoutSeconds = config.options.timeout,
    )

    // pi discovers .agents/skills natively (walking up from cwd to the git root).
    private val skillsDir: File = File(AGENTS_SKILLS_DIR)

    // When base_url is set, pi gets a generated config dir via PI_CODING_AGENT_DIR
    // (hermetic run, the user's ~/.pi/agent is not involved).
    private val runEnv: Map<String, String> = piAgentDirEnv(config.model, config.options.baseUrl)

    override fun setup(skillName: String) {
        if (findExecutable(bin) == null) {
            throw HarnessError("[pi] бинарь не найден: $bin")
        }
        val skillFile = File(File(skillsDir, skillName), "SKILL.md")
        if (!skillFile.isFile) {
            throw HarnessError("[pi] скилл '$skillName' не найден: $skillFile")
        }
        logger.info { "[pi] exec:\n${executor.invocationTemplate(runEnv)}" }
    }

    override fun run(prompt: String, skillName: String?): RunResult =
        executor.run(prompt, skillName, env = runEnv)
}

private val overrideJson = Json { prettyPrint = false }

// Generates a temporary pi config dir with a models.json for the "provider/id" model and passes
// it via PI_CODING_AGENT_DIR; base_url is the server root without /v1. Empty result (no base_url
// or no provider in the model) — pi uses its own ~/.pi/agent.
internal fun piAgentDirEnv(model: String, baseUrl: String?): Map<String, String> {
    if (baseUrl.isNullOrBlank()) return emptyMap()
    val provider = model.substringBefore('/', missingDelimiterValue = "")
    val modelId = model.substringAfter('/', missingDelimiterValue = "")
    if (provider.isEmpty() || modelId.isEmpty()) return emptyMap()

    val models = buildJsonObject {
        putJsonObject("providers") {
            putJsonObject(provider) {
                put("baseUrl", baseUrl.trimEnd('/'))
                put("api", "openai-responses")
                put("apiKey", "local")
                putJsonArray("models") {
                    addJsonObject { put("id", modelId) }
                }
            }
        }
    }
    val dir = Files.createTempDirectory("pi-agent-dir").toFile().apply { deleteOnExit() }
    File(dir, "models.json").writeText(overrideJson.encodeToString(models))
    return mapOf("PI_CODING_AGENT_DIR" to dir.absolutePath)
}
