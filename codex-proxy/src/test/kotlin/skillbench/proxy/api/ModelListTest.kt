package skillbench.proxy.api

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.*
import skillbench.proxy.config.ApiContract
import skillbench.proxy.domain.AvailableModel
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.ModelCatalog
import kotlin.test.*

class ModelListTest {
    private val catalog = ModelCatalog {
        listOf(AvailableModel("alpha", "Alpha"), AvailableModel("beta", "Beta"))
    }

    private fun ApplicationTestBuilder.installProxy(contract: ApiContract, models: ModelCatalog = catalog) {
        application {
            codexModule(contract, models) { error("Listing models must not generate a completion") }
        }
    }

    private suspend fun ApplicationTestBuilder.models(
        path: String = "/v1/models",
        expected: HttpStatusCode = HttpStatusCode.OK,
    ): JsonObject {
        val response = client.get(path)
        assertEquals(expected, response.status)
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    @Test
    fun anthropicListsNamesAndPageBoundaries() = testApplication {
        installProxy(ApiContract.ANTHROPIC)
        val result = models()
        val first = result.getValue("data").jsonArray.first().jsonObject
        assertEquals(JsonPrimitive("alpha"), first["id"])
        assertEquals(JsonPrimitive("Alpha"), first["display_name"])
        assertEquals(JsonPrimitive("model"), first["type"])
        assertEquals(JsonPrimitive("alpha"), result["first_id"])
        assertEquals(JsonPrimitive("beta"), result["last_id"])
        assertEquals(JsonPrimitive(false), result["has_more"])
        assertEquals(HttpStatusCode.NotFound, client.get("/models").status)
    }

    @Test
    fun emptyAnthropicListHasNoCursors() = testApplication {
        installProxy(ApiContract.ANTHROPIC, ModelCatalog { emptyList() })
        val result = models()
        assertTrue(result.getValue("data").jsonArray.isEmpty())
        assertEquals(JsonNull, result["first_id"])
        assertEquals(JsonNull, result["last_id"])
    }

    @Test
    fun openAiListsModelsWithAndWithoutVersionPrefix() = testApplication {
        installProxy(ApiContract.OPENAI)
        val result = models()
        assertEquals(result, models("/models"))
        assertEquals(JsonPrimitive("list"), result["object"])
        val data = result.getValue("data").jsonArray
        assertEquals(listOf("alpha", "beta"), data.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        assertEquals(JsonPrimitive("model"), data.first().jsonObject["object"])
        assertEquals(JsonPrimitive("openai"), data.first().jsonObject["owned_by"])
        assertFalse("has_more" in result)
    }

    @Test
    fun anthropicReportsCatalogFailure() = testApplication {
        installProxy(ApiContract.ANTHROPIC, ModelCatalog { throw CodexFailure("offline") })
        val result = models(expected = HttpStatusCode.BadGateway)
        assertEquals(JsonPrimitive("error"), result["type"])
        assertEquals(JsonPrimitive("offline"), result.getValue("error").jsonObject["message"])
    }

    @Test
    fun openAiReportsCatalogTimeout() = testApplication {
        installProxy(ApiContract.OPENAI, ModelCatalog { throw CodexFailure("timeout", timeout = true) })
        val result = models(expected = HttpStatusCode.GatewayTimeout)
        assertFalse("type" in result)
        assertEquals(JsonPrimitive("timeout"), result.getValue("error").jsonObject["message"])
    }
}
