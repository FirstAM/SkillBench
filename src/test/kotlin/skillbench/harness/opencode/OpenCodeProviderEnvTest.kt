package skillbench.harness.opencode

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenCodeProviderEnvTest {

    private fun providerBlock(env: Map<String, String>) =
        Json.parseToJsonElement(File(env.getValue("OPENCODE_CONFIG")).readText())
            .jsonObject["provider"]!!.jsonObject

    @Test
    fun generatesFullProviderConfig() {
        val env = openCodeConfigEnv("ollama-cpp/gemma-4-12B", "http://gpu-box:8080")

        assertTrue(env["OPENCODE_CONFIG"] != null, "должен вернуться OPENCODE_CONFIG")
        val ollama = providerBlock(env)["ollama-cpp"]!!.jsonObject

        assertEquals("@ai-sdk/openai-compatible", ollama["npm"]!!.jsonPrimitive.content)
        assertEquals("http://gpu-box:8080/v1", ollama["options"]!!.jsonObject["baseURL"]!!.jsonPrimitive.content)
        // the harness model is written into models — otherwise opencode won't find it in a clean config
        assertTrue("gemma-4-12B" in ollama["models"]!!.jsonObject, "модель должна быть в provider.models")
    }

    @Test
    fun appendsV1OnceRegardlessOfTrailingSlash() {
        val env = openCodeConfigEnv("ollama-cpp/m", "http://localhost:8080/")
        val baseUrl = providerBlock(env)["ollama-cpp"]!!.jsonObject["options"]!!
            .jsonObject["baseURL"]!!.jsonPrimitive.content
        assertEquals("http://localhost:8080/v1", baseUrl)
    }

    @Test
    fun emptyWhenNoBaseUrl() {
        assertTrue(openCodeConfigEnv("ollama-cpp/gemma", null).isEmpty())
        assertTrue(openCodeConfigEnv("ollama-cpp/gemma", "  ").isEmpty())
    }

    @Test
    fun emptyWhenModelHasNoProviderOrModelId() {
        assertTrue(openCodeConfigEnv("bare-model", "http://localhost:8080").isEmpty())
        assertTrue(openCodeConfigEnv("ollama-cpp/", "http://localhost:8080").isEmpty())
    }
}
