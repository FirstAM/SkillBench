package skillbench.harness.claudecode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaudeCodeOutputTest {

    @Test
    fun parsesResultSessionAndUsage() {
        val stdout = """
            {"type":"result","subtype":"success","is_error":false,"result":"PROBE_MARKER_7F3A_OK",
             "session_id":"abc-123","total_cost_usd":0.01,
             "usage":{"input_tokens":10,"output_tokens":5,"cache_read_input_tokens":7,"cache_creation_input_tokens":3}}
        """.trimIndent()

        val output = parseClaudeCodeOutput(stdout)

        assertEquals("PROBE_MARKER_7F3A_OK", output.finalText)
        assertEquals("abc-123", output.sessionId)
        assertEquals(10, output.tokens.input)
        assertEquals(5, output.tokens.output)
        assertEquals(7, output.tokens.cacheRead)
        assertEquals(3, output.tokens.cacheWrite)
    }

    @Test
    fun fallsBackToRawStdoutWhenNotJson() {
        val output = parseClaudeCodeOutput("plain text answer\n")
        assertEquals("plain text answer", output.finalText)
        assertNull(output.sessionId)
        assertEquals(0, output.tokens.total)
    }

    @Test
    fun envRedirectsBaseUrlAndAddsDummyKeyOnlyWithoutRealOne() {
        val env = claudeCodeEnv("http://localhost:8090/", existingApiKey = null)
        assertEquals("http://localhost:8090", env["ANTHROPIC_BASE_URL"])
        assertEquals("local", env["ANTHROPIC_API_KEY"])

        val envWithKey = claudeCodeEnv("http://localhost:8090", existingApiKey = "sk-real")
        assertTrue("ANTHROPIC_API_KEY" !in envWithKey, "настоящий ключ из окружения не должен перетираться")
    }

    @Test
    fun envEmptyWhenNoBaseUrl() {
        assertTrue(claudeCodeEnv(null, existingApiKey = null).isEmpty())
        assertTrue(claudeCodeEnv("  ", existingApiKey = null).isEmpty())
    }
}
