package skillbench.harness.cursor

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

class CursorHarness(
    private val config: HarnessConfig,
    shell: ShellRunner,
) : Harness {
    override val type: ClientType = ClientType.CURSOR
    override val model: String get() = config.model

    private val bin: String = config.options.bin ?: "cursor-agent"

    private val executor = CursorExecutor(
        model = config.model,
        shell = shell,
        bin = bin,
        timeoutSeconds = config.options.timeout,
    )

    // cursor-agent scans only .cursor/skills, so setup() copies the skills there
    // from the shared .agents/skills (same approach as claude-code).
    private val skillsDir: File = File(AGENTS_SKILLS_DIR)

    init {
        // Models are served by Cursor's own backend — there is no endpoint to redirect.
        if (!config.options.baseUrl.isNullOrBlank()) {
            throw HarnessError("[cursor] base_url не поддерживается: cursor-agent ходит только в бэкенд Cursor (убери options.base_url)")
        }
    }

    override fun setup(skillName: String) {
        if (findExecutable(bin) == null) {
            throw HarnessError("[cursor] бинарь не найден: $bin")
        }
        val skillFile = File(File(skillsDir, skillName), "SKILL.md")
        if (!skillFile.isFile) {
            throw HarnessError("[cursor] скилл '$skillName' не найден: $skillFile")
        }
        copySkillsInto(skillsDir, File(CURSOR_SKILLS_DIR), logTag = "cursor")
        val visibleSkill = File(File(CURSOR_SKILLS_DIR, skillName), "SKILL.md")
        if (!visibleSkill.isFile) {
            throw HarnessError("[cursor] скилл '$skillName' не скопировался в $CURSOR_SKILLS_DIR")
        }
        if (System.getenv("CURSOR_API_KEY") == null) {
            logger.info { "[cursor] CURSOR_API_KEY не задан — рассчитываю на выполненный `cursor-agent login`" }
        }
        logger.info { "[cursor] exec:\n${executor.invocationTemplate()}" }
    }

    override fun run(prompt: String, skillName: String?): RunResult =
        executor.run(prompt, skillName)

    companion object {
        // Project-local skills location that cursor-agent actually scans.
        const val CURSOR_SKILLS_DIR = ".cursor/skills"
    }
}
