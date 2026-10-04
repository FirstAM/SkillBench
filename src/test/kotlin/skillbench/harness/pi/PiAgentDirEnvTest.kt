package skillbench.harness.pi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PiAgentDirEnvTest {

    private fun providerBlock(env: Map<String, String>) =
        Json.parseToJsonElement(File(env.getValue("PI_CODING_AGENT_DIR"), "models.json").readText())
            .jsonObject["providers"]!!.jsonObject

    @Test
    fun generatesAgentDirWithModelsJson() {
        val env = piAgentDirEnv("llamacpp/gemma-4-12B", "http://gpu-box:8080")

        assertTrue(env["PI_CODING_AGENT_DIR"] != null, "должен вернуться PI_CODING_AGENT_DIR")
        val llamacpp = providerBlock(env)["llamacpp"]!!.jsonObject

        assertEquals("http://gpu-box:8080", llamacpp["baseUrl"]!!.jsonPrimitive.content)
        assertEquals("openai-responses", llamacpp["api"]!!.jsonPrimitive.content)
        // the harness model is written into models — otherwise pi won't find it in a clean config
        val modelIds = llamacpp["models"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("gemma-4-12B"), modelIds)
    }

    @Test
    fun trimsTrailingSlashInBaseUrl() {
        val env = piAgentDirEnv("llamacpp/m", "http://localhost:8080/")
        val baseUrl = providerBlock(env)["llamacpp"]!!.jsonObject["baseUrl"]!!.jsonPrimitive.content
        assertEquals("http://localhost:8080", baseUrl)
    }

    @Test
    fun emptyWhenNoBaseUrl() {
        assertTrue(piAgentDirEnv("llamacpp/gemma", null).isEmpty())
        assertTrue(piAgentDirEnv("llamacpp/gemma", "  ").isEmpty())
    }

    @Test
    fun emptyWhenModelHasNoProviderOrModelId() {
        assertTrue(piAgentDirEnv("bare-model", "http://localhost:8080").isEmpty())
        assertTrue(piAgentDirEnv("llamacpp/", "http://localhost:8080").isEmpty())
    }
}
