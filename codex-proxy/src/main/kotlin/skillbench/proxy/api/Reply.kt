package skillbench.proxy.api

import kotlinx.serialization.json.Json
import java.util.UUID

internal val wireJson = Json { ignoreUnknownKeys = true }

internal interface Reply<Body : Any> {
    val body: Body
    fun events(): Sequence<StreamEvent>
}

internal fun id(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "")
