package skillbench.proxy.infrastructure.exec

import kotlinx.coroutines.runBlocking
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.ThreadReason
import skillbench.proxy.domain.TurnObserver
import skillbench.proxy.infrastructure.CodexCli
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

class ExecBackendTest {
    @Test
    fun cliUsesStdinAndEnforcesTimeout() = runBlocking {
        val dir = Files.createTempDirectory("fake-codex").toFile()
        try {
            val fake = dir.resolve("codex")
            val codex = CodexCli(fake.path, dir.toPath().resolve("home"))
            fake.writeText("""#!/bin/sh
                |set -eu
                |test "${'$'}CODEX_HOME" = "${codex.home}"
                |test -d "${'$'}CODEX_HOME"
                |test "$2" = --json
                |test "$3" = --output-last-message
                |echo '{"text":"ok","calls":[]}' > "$4"
                |while [ "$1" != "--model" ]; do shift; done
                |test "$2" = alpha
                |test -s "$4"
                |read -r instructions
                |test "${'$'}instructions" = "private rules"
                |grep -q input_schema
                |echo '{"type":"thread.started","thread_id":"exec-1"}'
                |echo '{"type":"item.completed"}'
                |echo '{"type":"turn.completed","usage":{"input_tokens":20,"output_tokens":5,"cached_input_tokens":9,"reasoning_output_tokens":2}}'
            """.trimMargin())
            fake.setExecutable(true)
            val request = CompletionRequest("alpha", "input_schema", listOf("read"), developerInstructions = "private rules")
            val threadIds = mutableListOf<String?>()
            val observer = object : TurnObserver {
                override fun selected(threadId: String?, reason: ThreadReason, skipped: Int, prompt: String) {
                    assertEquals(ThreadReason.EXEC, reason)
                    threadIds.add(threadId)
                }

                override fun compacted(turnId: String) = Unit
            }
            val result = ExecBackend(codex).complete(request.copy(observer = observer), null)
            assertEquals("exec-1", threadIds.single())
            assertEquals("ok", result.text)
            assertEquals(TokenUsage(20, 5, 9, 2), result.usage)
            fake.writeText("#!/bin/sh\necho 'model_not_found sensitive' >&2\nexit 17\n")
            val failure = assertFailsWith<CodexFailure> { ExecBackend(codex).complete(request, null) }
            assertEquals(17, failure.exitCode)
            assertEquals("Codex failed for alpha (model unavailable)", failure.message)
            fake.writeText("#!/bin/sh\nexec sleep 30\n")
            val complete = CompleteRequest(ExecBackend(codex), 1.seconds) { null }
            assertTrue(assertFailsWith<CodexFailure> { complete.execute(request) }.timeout)
        } finally {
            dir.deleteRecursively()
        }
    }
}
