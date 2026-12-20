package skillbench.proxy.infrastructure.exec

import kotlinx.coroutines.runBlocking
import skillbench.proxy.application.CompleteRequest
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.TokenUsage
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

class ExecBackendTest {
    @Test
    fun cliUsesStdinAndEnforcesTimeout() = runBlocking {
        val dir = Files.createTempDirectory("fake-codex").toFile()
        try {
            val fake = dir.resolve("codex")
            fake.writeText("""#!/bin/sh
                |set -eu
                |test "$2" = --json
                |test "$3" = --output-last-message
                |echo '{"text":"ok","calls":[]}' > "$4"
                |while [ "$1" != "--model" ]; do shift; done
                |test "$2" = alpha
                |test -s "$4"
                |read -r instructions
                |test "${'$'}instructions" = "private rules"
                |grep -q input_schema
                |echo '{"type":"item.completed"}'
                |echo '{"type":"turn.completed","usage":{"input_tokens":20,"output_tokens":5,"cached_input_tokens":9,"reasoning_output_tokens":2}}'
            """.trimMargin())
            fake.setExecutable(true)
            val request = CompletionRequest("alpha", "input_schema", listOf("read"), developerInstructions = "private rules")
            val result = ExecBackend(fake.path).complete(request, null)
            assertEquals("ok", result.text)
            assertEquals(TokenUsage(20, 5, 9, 2), result.usage)
            fake.writeText("#!/bin/sh\necho 'model_not_found sensitive' >&2\nexit 17\n")
            val failure = assertFailsWith<CodexFailure> { ExecBackend(fake.path).complete(request, null) }
            assertEquals(17, failure.exitCode)
            assertEquals("Codex failed for alpha (model unavailable)", failure.message)
            fake.writeText("#!/bin/sh\nexec sleep 30\n")
            val complete = CompleteRequest(ExecBackend(fake.path), 1.seconds) { null }
            assertTrue(assertFailsWith<CodexFailure> { complete.execute(request) }.timeout)
        } finally {
            dir.deleteRecursively()
        }
    }
}
