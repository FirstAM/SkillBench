package skillbench.harness.claudecode

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.error.HarnessError
import skillbench.harness.AGENTS_SKILLS_DIR
import skillbench.harness.Harness
import skillbench.harness.copySkillsInto
import skillbench.harness.findExecutable
import skillbench.model.RunResult
import skillbench.shell.ShellRunner
import java.io.File

private val logger = KotlinLogging.logger {}

class ClaudeCodeHarness(
    private val config: HarnessConfig,
    shell: ShellRunner,
) : Harness {
    override val type: ClientType = ClientType.CLAUDE_CODE
    override val model: String get() = config.model

    private val bin: String = config.options.bin ?: "claude"

    private val executor = ClaudeCodeExecutor(
        model = config.model,
        shell = shell,
        bin = bin,
        timeoutSeconds = config.options.timeout,
    )

    // claude-code scans only .claude/skills (no .agents support: issue #31005),
    // so setup() copies the skills there from the shared .agents/skills.
    private val skillsDir: File = File(AGENTS_SKILLS_DIR)

    // When base_url is set, claude CLI is pointed at that Anthropic-compatible endpoint.
    private val runEnv: Map<String, String> = claudeCodeEnv(config.options.baseUrl)

    override fun setup(skillName: String) {
        if (findExecutable(bin) == null) {
            throw HarnessError("[claude-code] бинарь не найден: $bin")
        }
        val skillFile = File(File(skillsDir, skillName), "SKILL.md")
        if (!skillFile.isFile) {
            throw HarnessError("[claude-code] скилл '$skillName' не найден: $skillFile")
        }
        copySkillsToClaudeDir(skillsDir, File(CLAUDE_SKILLS_DIR))
        val visibleSkill = File(File(CLAUDE_SKILLS_DIR, skillName), "SKILL.md")
        if (!visibleSkill.isFile) {
            throw HarnessError("[claude-code] скилл '$skillName' не скопировался в $CLAUDE_SKILLS_DIR")
        }
        logger.info { "[claude-code] exec:\n${executor.invocationTemplate(runEnv)}" }
    }

    override fun run(prompt: String, skillName: String?): RunResult =
        executor.run(prompt, skillName, env = runEnv)

    companion object {
        // Project-local skills location that claude-code actually scans.
        const val CLAUDE_SKILLS_DIR = ".claude/skills"
    }
}

// Copies all skills from .agents/skills into .claude/skills — the only folder claude-code scans.
internal fun copySkillsToClaudeDir(sourceDir: File, targetDir: File) =
    copySkillsInto(sourceDir, targetDir, logTag = "claude-code")

// base_url is any Anthropic-compatible endpoint: a gateway or llama-server itself (it serves
// /v1/messages). The dummy key is for servers without auth; a real ANTHROPIC_API_KEY is not overridden.
internal fun claudeCodeEnv(
    baseUrl: String?,
    existingApiKey: String? = System.getenv("ANTHROPIC_API_KEY"),
): Map<String, String> {
    if (baseUrl.isNullOrBlank()) return emptyMap()
    val env = mutableMapOf("ANTHROPIC_BASE_URL" to baseUrl.trimEnd('/'))
    if (existingApiKey == null) {
        env["ANTHROPIC_API_KEY"] = "local"
    }
    return env
}
