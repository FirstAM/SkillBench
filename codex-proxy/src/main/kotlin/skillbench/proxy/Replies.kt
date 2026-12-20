package skillbench.proxy

import kotlinx.serialization.json.*
import java.time.Instant

internal fun obj(vararg fields: Pair<String, Any?>) = buildJsonObject {
    for ((key, value) in fields) {
        when (value) {
            null -> put(key, JsonNull)
            is String -> put(key, value)
            is Number -> put(key, value)
            is JsonElement -> put(key, value)
            else -> error("Unsupported field $key")
        }
    }
}

internal fun array(item: JsonObject) = JsonArray(listOf(item))
internal val empty = JsonArray(emptyList())
private val tokens = obj("input_tokens" to 0, "output_tokens" to 0)
private fun JsonObject.with(vararg fields: Pair<String, Any?>) = JsonObject(this + obj(*fields))

internal sealed class Reply {
    abstract val body: JsonObject
    abstract fun events(): Sequence<JsonObject>
}

internal class Messages(model: String, answer: Answer) : Reply() {
    private val blocks = buildList {
        if (answer.text.isNotEmpty()) {
            add(obj("type" to "text", "text" to answer.text))
        }
        answer.calls.forEach {
            add(obj("type" to "tool_use", "id" to it.id, "name" to it.name, "input" to it.input))
        }
    }
    private val stop = obj("stop_reason" to if (answer.calls.isEmpty()) "end_turn" else "tool_use", "stop_sequence" to null)
    private val start = obj("id" to id("msg_"), "type" to "message", "role" to "assistant", "model" to model,
        "content" to empty, "usage" to tokens, "stop_reason" to null, "stop_sequence" to null)
    override val body = JsonObject(start.with("content" to JsonArray(blocks)) + stop)

    override fun events() = sequence {
        yield(obj("type" to "message_start", "message" to start))
        for ((index, block) in blocks.withIndex()) {
            val tool = block.string("type") == "tool_use"
            val initial = if (tool) block.with("input" to obj()) else block.with("text" to "")
            val delta = if (tool) {
                obj("type" to "input_json_delta", "partial_json" to block.getValue("input").toString())
            } else {
                obj("type" to "text_delta", "text" to block.string("text"))
            }
            yield(obj("type" to "content_block_start", "index" to index, "content_block" to initial))
            yield(obj("type" to "content_block_delta", "index" to index, "delta" to delta))
            yield(obj("type" to "content_block_stop", "index" to index))
        }
        yield(obj("type" to "message_delta", "delta" to stop, "usage" to tokens))
        yield(obj("type" to "message_stop"))
    }
}

internal class Chat(model: String, private val answer: Answer) : Reply() {
    private val base = obj("id" to id("chatcmpl-"), "created" to Instant.now().epochSecond, "model" to model)
    private val calls = answer.calls.map {
        obj("type" to "function", "id" to it.id,
            "function" to obj("name" to it.name, "arguments" to it.input.toString()))
    }
    private val reason = if (calls.isEmpty()) "stop" else "tool_calls"
    private val message = obj("role" to "assistant", "content" to answer.text.ifEmpty { null }).let {
        if (calls.isEmpty()) it else it.with("tool_calls" to JsonArray(calls))
    }
    override val body = base.with("object" to "chat.completion",
        "choices" to array(obj("index" to 0, "message" to message, "finish_reason" to reason)),
        "usage" to obj("prompt_tokens" to 0, "completion_tokens" to 0, "total_tokens" to 0))

    private fun chunk(delta: JsonObject, finish: String? = null) = base.with("object" to "chat.completion.chunk",
        "choices" to array(obj("index" to 0, "delta" to delta, "finish_reason" to finish)))

    override fun events() = sequence {
        yield(chunk(obj("role" to "assistant")))
        if (answer.text.isNotEmpty()) {
            yield(chunk(obj("content" to answer.text)))
        }
        for ((index, call) in calls.withIndex()) {
            yield(chunk(obj("tool_calls" to array(call.with("index" to index)))))
        }
        yield(chunk(obj(), reason))
    }
}

internal class Responses(model: String, answer: Answer) : Reply() {
    private val output = buildList {
        if (answer.text.isNotEmpty()) {
            add(obj("id" to id("msg_"), "type" to "message", "role" to "assistant", "status" to "completed",
                "content" to array(obj("type" to "output_text", "text" to answer.text, "annotations" to empty))))
        }
        answer.calls.forEach {
            add(obj("id" to id("fc_"), "type" to "function_call", "name" to it.name, "call_id" to it.id,
                "arguments" to it.input.toString(), "status" to "completed"))
        }
    }
    private val start = obj("id" to id("resp_"), "object" to "response", "model" to model,
        "created_at" to Instant.now().epochSecond, "status" to "in_progress", "output" to empty)
    override val body = start.with("status" to "completed", "output" to JsonArray(output),
        "usage" to tokens.with("total_tokens" to 0))

    override fun events() = sequence {
        yield(obj("type" to "response.created", "response" to start))
        yield(obj("type" to "response.in_progress", "response" to start))
        for ((index, item) in output.withIndex()) {
            val tool = item.string("type") == "function_call"
            val initial = item.with("status" to "in_progress")
            val added = if (tool) initial.with("arguments" to "") else initial.with("content" to empty)
            yield(obj("type" to "response.output_item.added", "output_index" to index, "item" to added))
            val ref = obj("item_id" to item.string("id"), "output_index" to index)
            if (tool) {
                val args = item.string("arguments")
                yield(ref.with("type" to "response.function_call_arguments.delta", "delta" to args))
                yield(ref.with("type" to "response.function_call_arguments.done", "arguments" to args))
            } else {
                val part = item.getValue("content").jsonArray.single().jsonObject
                val content = ref.with("content_index" to 0)
                yield(content.with("type" to "response.content_part.added", "part" to part.with("text" to "")))
                yield(content.with("type" to "response.output_text.delta", "delta" to part.string("text")))
                yield(content.with("type" to "response.output_text.done", "text" to part.string("text")))
                yield(content.with("type" to "response.content_part.done", "part" to part))
            }
            yield(obj("type" to "response.output_item.done", "output_index" to index, "item" to item))
        }
        yield(obj("type" to "response.completed", "response" to body))
    }.mapIndexed { index, event -> event.with("sequence_number" to index) }
}
