package skillbench.proxy.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

// Some wire fields accept either a string or a structured value without a type tag.
@Serializable(with = TextOrSerializer::class)
internal sealed interface TextOr<out T> {
    data class Text(val text: String) : TextOr<Nothing>
    data class Value<T>(val value: T) : TextOr<T>
}

internal class TextOrSerializer<T>(private val nested: KSerializer<T>) : KSerializer<TextOr<T>> {
    override val descriptor = nested.descriptor

    override fun deserialize(decoder: Decoder): TextOr<T> {
        val input = decoder as JsonDecoder
        val element = input.decodeJsonElement()
        if (element is JsonPrimitive && element.isString) {
            return TextOr.Text(element.content)
        }
        return TextOr.Value(input.json.decodeFromJsonElement(nested, element))
    }

    override fun serialize(encoder: Encoder, value: TextOr<T>) {
        when (value) {
            is TextOr.Text -> encoder.encodeString(value.text)
            is TextOr.Value -> encoder.encodeSerializableValue(nested, value.value)
        }
    }
}

internal inline fun <T> TextOr<List<T>>.instructionText(crossinline text: (T) -> String?): String {
    return when (this) {
        is TextOr.Text -> this.text
        is TextOr.Value -> value.joinToString("\n") { requireNotNull(text(it)) { "Expected text instructions" } }
    }
}
