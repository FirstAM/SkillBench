package skillbench.proxy.infrastructure

import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import kotlin.test.*

class StructuredOutputTest {
    @Test
    fun validatesToolNamesAndArgumentObjects() {
        val request = CompletionRequest("alpha", "read", listOf("read"))
        val valid = """{"text":"","calls":[{"name":"read","arguments":"{}"}]}"""
        assertEquals("read", StructuredOutput.decode(request, valid).calls.single().name)
        for (bad in listOf("bad", "{}", valid.replace("read", "write"), valid.replace("{}", "[]"))) {
            assertFailsWith<CodexFailure> { StructuredOutput.decode(request, bad) }
        }
    }
}
