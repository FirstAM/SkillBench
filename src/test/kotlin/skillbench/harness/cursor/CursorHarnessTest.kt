package skillbench.harness.cursor

import skillbench.config.ClientType
import skillbench.config.HarnessConfig
import skillbench.config.HarnessOptions
import skillbench.error.HarnessError
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CursorHarnessTest {

    private val shell = object : ShellRunner {
        override fun run(cmd: List<String>, cwd: File?, timeoutSeconds: Long, env: Map<String, String>): ShellResult =
            ShellResult("", "", 0)
    }

    @Test
    fun rejectsBaseUrl() {
        val error = assertFailsWith<HarnessError> {
            CursorHarness(
                HarnessConfig(
                    client = ClientType.CURSOR,
                    model = "auto",
                    options = HarnessOptions(baseUrl = "http://localhost:8080"),
                ),
                shell,
            )
        }
        assertContains(error.message.orEmpty(), "base_url")
    }

    @Test
    fun buildsHeadlessPrintCommand() {
        val command = CursorExecutor(model = "sonnet-4.5", shell = shell).buildCommand("who are you")
        assertEquals(
            listOf("cursor-agent", "-p", "--output-format", "text", "--force", "--model", "sonnet-4.5", "who are you"),
            command,
        )
    }
}
