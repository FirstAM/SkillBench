package skillbench.health

import kotlinx.serialization.Serializable

@Serializable
data class LocalModelsResponse(
    val data: List<LocalModelData> = emptyList(),
    val models: List<LocalModelInfo> = emptyList(),
) {
    // All identifiers under which the server knows the loaded models.
    fun modelIds(): List<String> =
        (data.flatMap { listOf(it.id) + it.aliases } + models.flatMap { listOf(it.name, it.model) })
            .filter { it.isNotBlank() }
            .distinct()
}

@Serializable
data class LocalModelData(
    val id: String = "",
    val aliases: List<String> = emptyList(),
)

@Serializable
data class LocalModelInfo(
    val name: String = "",
    val model: String = "",
)
