package skillbench.harness

import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.error.HarnessError
import skillbench.harness.claudecode.ClaudeCodeHarness
import skillbench.harness.cursor.CursorHarness
import skillbench.harness.opencode.OpenCodeHarness
import skillbench.harness.pi.PiHarness
import skillbench.shell.ShellRunner

class HarnessFactory(
    private val shell: ShellRunner,
) {
    private val builders: Map<ClientType, (HarnessConfig) -> Harness> = mapOf(
        ClientType.OPENCODE to { config -> OpenCodeHarness(config, shell) },
        ClientType.CLAUDE_CODE to { config -> ClaudeCodeHarness(config, shell) },
        ClientType.PI to { config -> PiHarness(config, shell) },
        ClientType.CURSOR to { config -> CursorHarness(config, shell) },
    )

    fun create(config: HarnessConfig): Harness =
        builders[config.client]?.invoke(config)
            ?: throw HarnessError(
                "неизвестный client: '${config.client}' (есть: ${builders.keys.joinToString(", ")})"
            )
}
