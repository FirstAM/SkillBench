package skillbench.harness.opencode

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

private val logger = KotlinLogging.logger {}

class OpenCodeHarness(
    private val config: HarnessConfig,
    shell: ShellRunner,
) : Harness {
    override val type: ClientType = ClientType.OPENCODE
    override val model: String get() = config.model

    private val bin: String = config.options.bin ?: "opencode"

    private val executor = OpenCodeExecutor(
        model = config.model,
        shell = shell,
        bin = bin,
        timeoutSeconds = config.options.timeout
    )

    // Skills are looked up project-locally in .agents/skills (see AGENTS_SKILLS_DIR).
    private val skillsDir: File = File(AGENTS_SKILLS_DIR)

    // env for opencode: when base_url is set, skillbench generates the FULL provider config for the
    // model and passes it via OPENCODE_CONFIG. In a clean container (without a global opencode.jsonc)
    // this is the entire config; on a dev machine it is merged on top of the global one.
    // Empty if base_url is not set — then the agent takes the provider from its own opencode.jsonc.
    private val runEnv: Map<String, String> = openCodeConfigEnv(config.model, config.options.baseUrl)

    override fun setup(skillName: String) {
        if (findExecutable(bin) == null) {
            throw HarnessError("[opencode] бинарь не найден: $bin")
        }
        val skillFile = File(File(skillsDir, skillName), "SKILL.md")
        if (!skillFile.isFile) {
            throw HarnessError("[opencode] скилл '$skillName' не найден: $skillFile")
        }
        logger.info { "[opencode] exec:\n${executor.invocationTemplate(runEnv)}" }
    }

    override fun run(prompt: String, skillName: String?): RunResult =
        executor.run(prompt, skillName, env = runEnv)
}

private val overrideJson = Json { prettyPrint = false }

// Provider npm package for OpenAI-compatible local servers (llama-server, ollama, etc.).
private const val OPENAI_COMPATIBLE_NPM = "@ai-sdk/openai-compatible"

// Generates a self-contained opencode provider config for the harness model and passes it
// via a temporary OPENCODE_CONFIG. In a clean container (no global opencode.jsonc) this
// becomes the entire config; on a dev machine it is deep-merged on top of the global one, adding/
// overriding only this provider and its model. Provider = model prefix before '/',
// model = suffix; base_url is the server root without /v1 (skillbench appends /v1 itself).
// Empty if base_url is not set — then the provider is taken from the existing opencode.jsonc.
internal fun openCodeConfigEnv(model: String, baseUrl: String?): Map<String, String> {
    if (baseUrl.isNullOrBlank()) return emptyMap()
    val provider = model.substringBefore('/', missingDelimiterValue = "")
    val modelId = model.substringAfter('/', missingDelimiterValue = "")
    if (provider.isEmpty() || modelId.isEmpty()) return emptyMap()

    val config = buildJsonObject {
        put("\$schema", "https://opencode.ai/config.json")
        putJsonObject("provider") {
            putJsonObject(provider) {
                put("npm", OPENAI_COMPATIBLE_NPM)
                put("name", provider)
                putJsonObject("options") {
                    put("baseURL", "${baseUrl.trimEnd('/')}/v1")
                }
                putJsonObject("models") {
                    putJsonObject(modelId) {
                        put("name", modelId)
                    }
                }
            }
        }
    }
    val file = File.createTempFile("opencode-config", ".json").apply {
        deleteOnExit()
        writeText(overrideJson.encodeToString(config))
    }
    return mapOf("OPENCODE_CONFIG" to file.absolutePath)
}
