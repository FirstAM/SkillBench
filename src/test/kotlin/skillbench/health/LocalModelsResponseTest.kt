package skillbench.health

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertTrue

class LocalModelsResponseTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val serverBody = """
        {
          "models": [
            { "name": "gemma-4-12B-it-qat-UD-Q4_K_XL.gguf", "model": "gemma-4-12B-it-qat-UD-Q4_K_XL.gguf", "capabilities": ["completion"] }
          ],
          "object": "list",
          "data": [
            { "id": "gemma-4-12B-it-qat-UD-Q4_K_XL.gguf", "aliases": ["gemma-4-12B-it-qat-UD-Q4_K_XL.gguf"], "object": "model", "owned_by": "llamacpp" }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesModelIdsFromServerResponse() {
        val ids = json.decodeFromString(LocalModelsResponse.serializer(), serverBody).modelIds()
        assertTrue("gemma-4-12B-it-qat-UD-Q4_K_XL.gguf" in ids)
    }
}
