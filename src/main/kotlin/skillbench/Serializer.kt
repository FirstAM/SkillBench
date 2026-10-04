package skillbench

import kotlinx.serialization.json.Json

internal val defaultSerializer: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    prettyPrint = true
}
