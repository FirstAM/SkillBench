package skillbench.proxy.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class ProxyOptionsTest {
    @Test
    fun selectsOneContractIndependentlyOfBackendAndPort() {
        assertEquals(ApiContract.ANTHROPIC, ProxyOptions(emptyArray()).contract)
        val options = ProxyOptions(arrayOf("exec", "8092", "openai", "--reasoning=low"))
        assertEquals(ApiContract.OPENAI, options.contract)
        assertEquals("exec", options.backend)
        assertEquals("low", options.effort)
    }

    @Test
    fun acceptsOnlyPositiveTimeoutSeconds() {
        assertEquals(42.seconds, ProxyOptions(emptyArray(), "42").timeout)
        for (invalid in listOf("0", "-1", "", "2s")) {
            assertFailsWith<IllegalArgumentException> { ProxyOptions(emptyArray(), invalid) }
        }
    }

    @Test
    fun rejectsMixedContracts() {
        assertFailsWith<IllegalArgumentException> { ProxyOptions(arrayOf("both")) }
        assertFailsWith<IllegalArgumentException> { ProxyOptions(arrayOf("anthropic", "openai")) }
    }
}
