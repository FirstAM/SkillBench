package skillbench.harness

import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.harness.claudecode.ClaudeCodeHarness
import skillbench.harness.cursor.CursorHarness
import skillbench.harness.opencode.OpenCodeHarness
import skillbench.harness.pi.PiHarness
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs

class HarnessFactoryTest {

    private val shell = object : ShellRunner {
        override fun run(cmd: List<String>, cwd: File?, timeoutSeconds: Long, env: Map<String, String>): ShellResult =
            ShellResult("", "", 0)
    }

    private fun create(client: ClientType) =
        HarnessFactory(shell).create(HarnessConfig(client = client, model = "provider/model"))

    @Test
    fun createsHarnessForEachAgentClient() {
        assertIs<OpenCodeHarness>(create(ClientType.OPENCODE))
        assertIs<ClaudeCodeHarness>(create(ClientType.CLAUDE_CODE))
        assertIs<PiHarness>(create(ClientType.PI))
        assertIs<CursorHarness>(create(ClientType.CURSOR))
    }
}
