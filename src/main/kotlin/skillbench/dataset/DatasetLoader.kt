package skillbench.dataset

import kotlinx.serialization.json.Json
import skillbench.error.DatasetError
import java.io.File

class DatasetLoader(private val json: Json) {

    fun load(path: String): Dataset {
        val file = File(path)
        if (!file.isFile) {
            throw DatasetError("dataset not found: $path")
        }

        val dataset = try {
            json.decodeFromString(Dataset.serializer(), file.readText())
        } catch (e: Exception) {
            throw DatasetError("invalid dataset $path: ${e.message}", e)
        }

        if (dataset.evals.isEmpty()) {
            throw DatasetError("датасет пуст: нет ни одного кейса")
        }
        if (dataset.evals.none { it.key == CaseKey.NEGATIVE }) {
            throw DatasetError("датасет должен содержать хотя бы один кейс с key=negative")
        }
        dataset.evals.forEach { case ->
            case.files.firstOrNull { !File(it.path).isFile }?.let {
                throw DatasetError("case#${case.id}: файл кейса не найден: ${it.path}")
            }
        }
        return dataset
    }
}
