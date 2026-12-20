package skillbench.proxy.api

import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondTextWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Writer

internal data class StreamEvent(val data: String, val name: String? = null)

internal inline fun <reified T> event(value: T, name: String? = null): StreamEvent {
    return StreamEvent(wireJson.encodeToString(value), name)
}

internal class StreamProtocol(
    val ping: StreamEvent? = null,
    val error: (ErrorDetails) -> StreamEvent,
)

internal suspend fun ApplicationCall.respondEventStream(
    protocol: StreamProtocol,
    operation: suspend () -> Sequence<StreamEvent>,
) {
    response.header("Cache-Control", "no-cache")
    response.header("X-Accel-Buffering", "no")
    respondTextWriter(ContentType.Text.EventStream) {
        streamEvents(protocol.ping, operation = operation)
    }
}

internal suspend fun Writer.streamEvents(
    ping: StreamEvent?,
    intervalMillis: Long = 10_000,
    operation: suspend () -> Sequence<StreamEvent>,
) = coroutineScope {
    // Commit the stream before waiting in the queue. Only this coroutine writes to it.
    send(null)
    val pending = async { operation() }
    while (true) {
        val events = withTimeoutOrNull(intervalMillis) { pending.await() }
        if (events != null) {
            events.forEach { send(it) }
            break
        }
        send(ping)
    }
}

private fun Writer.send(event: StreamEvent?) {
    if (event == null) {
        write(": keep-alive\n\n")
    } else {
        if (event.name != null) {
            write("event: ${event.name}\n")
        }
        write("data: ${event.data}\n\n")
    }
    flush()
}
