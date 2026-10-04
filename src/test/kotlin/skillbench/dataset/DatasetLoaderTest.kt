package skillbench.dataset

import kotlinx.serialization.json.Json
import skillbench.error.DatasetError
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DatasetLoaderTest {

    @Test
    fun loadsDateNormalizerDataset() {
        val dataset = DatasetLoader(Json { ignoreUnknownKeys = true }).load("example/datasets-examples/date-normalizer.json")

        assertEquals("date-normalizer", dataset.skillName)
        assertTrue(dataset.evals.size >= 10)
        assertEquals(dataset.evals.size, dataset.evals.map { it.id }.distinct().size)
    }

    @Test
    fun parsesTypedAssertionFormat() {
        val file = datasetFile(
            """
            {
              "skill_name": "typed",
              "global_assertions": [{ "text": "глобальная", "type": "spec" }],
              "evals": [
                {
                  "id": 1,
                  "key": "positive",
                  "prompt": "p",
                  "assertions": [{ "text": "типизированная", "type": "spec" }],
                  "fail_if": [{ "text": "гейт", "type": "spec" }]
                },
                { "id": 2, "key": "negative", "prompt": "n" }
              ]
            }
            """.trimIndent(),
        )

        val dataset = DatasetLoader(Json { ignoreUnknownKeys = true }).load(file.absolutePath)

        assertEquals(Assertion(text = "типизированная", type = "spec"), dataset.evals.first().assertions.single())
        assertEquals("[spec] гейт", dataset.evals.first().failIf.single().render())
        assertEquals("глобальная", dataset.globalAssertions.single().text)
    }

    @Test
    fun rejectsLegacyStringAssertionFormat() {
        val file = datasetFile(
            """
            {
              "skill_name": "legacy",
              "evals": [
                {
                  "id": 1,
                  "key": "negative",
                  "prompt": "p",
                  "assertions": ["строковая — старый формат"]
                }
              ]
            }
            """.trimIndent(),
        )

        assertFailsWith<DatasetError> {
            DatasetLoader(Json { ignoreUnknownKeys = true }).load(file.absolutePath)
        }
    }

    @Test
    fun loadsCaseFilesAndRendersInputPrompt() {
        val caseFile = java.io.File.createTempFile("baseline", ".java").apply {
            deleteOnExit()
            writeText("class BaseTest {}")
        }
        val file = datasetFile(
            """
            {
              "skill_name": "with-files",
              "evals": [
                {
                  "id": 1,
                  "key": "negative",
                  "prompt": "Добавь тест",
                  "files": [{ "path": "${caseFile.absolutePath}", "name": "BaseTest.java" }]
                }
              ]
            }
            """.trimIndent(),
        )

        val case = DatasetLoader(Json { ignoreUnknownKeys = true }).load(file.absolutePath).evals.single()

        assertEquals("BaseTest.java", case.files.single().displayName())
        val input = case.renderInputPrompt()
        assertTrue(input.startsWith("Добавь тест"))
        assertTrue(input.contains("### Файл: BaseTest.java"))
        assertTrue(input.contains("class BaseTest {}"))
    }

    @Test
    fun rejectsDatasetWithMissingCaseFile() {
        val file = datasetFile(
            """
            {
              "skill_name": "broken-files",
              "evals": [
                {
                  "id": 7,
                  "key": "negative",
                  "prompt": "p",
                  "files": [{ "path": "/no/such/baseline.java" }]
                }
              ]
            }
            """.trimIndent(),
        )

        val error = assertFailsWith<DatasetError> {
            DatasetLoader(Json { ignoreUnknownKeys = true }).load(file.absolutePath)
        }
        assertTrue(error.message!!.contains("case#7"))
    }

    private fun datasetFile(content: String): java.io.File =
        java.io.File.createTempFile("dataset-format", ".json").apply {
            deleteOnExit()
            writeText(content)
        }
}
