package skillbench.proxy.domain

internal data class AvailableModel(val id: String, val displayName: String)

internal fun interface ModelCatalog {
    suspend fun listModels(): List<AvailableModel>
}
