package skillbench.health

import skillbench.error.BackendError
import kotlin.test.Test
import kotlin.test.assertFailsWith

class LlamaServerCheckTest {

    @Test
    fun throwsBackendErrorWhenServerDown() {
        val check = LlamaServerCheck(url = "http://localhost:1/v1/models", requestTimeoutSeconds = 1)
        assertFailsWith<BackendError> { check.verify(listOf("any-model")) }
    }
}
