package mk.ry.redollars.net

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Only presentation data. Navigation always uses the link present in the message. */
@Serializable
data class LinkPreview(
    val title: String = "",
    val description: String = "",
    val image: String = "",
)

/**
 * Previews are optional enrichment. A malformed entry must never make a REST page or
 * a WS message undecodable. Bound what is kept in Room, including unrendered metadata.
 */
object LinkPreviewsSerializer : KSerializer<Map<String, LinkPreview>> {
    private val delegate = MapSerializer(String.serializer(), LinkPreview.serializer())
    override val descriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): Map<String, LinkPreview> {
        if (decoder !is JsonDecoder) return delegate.deserialize(decoder)
        val entries = decoder.decodeJsonElement() as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((url, value) in entries) {
                if (size >= 16) break
                if (value !is JsonObject || url.length !in 1..4096) continue
                val title = value.string("title").take(256)
                val description = value.string("description").take(512)
                val image = value.string("image").takeIf { it.length <= 4096 }.orEmpty()
                if (title.isNotEmpty() || description.isNotEmpty() || image.isNotEmpty()) {
                    put(url, LinkPreview(title, description, image))
                }
            }
        }
    }

    private fun JsonObject.string(key: String) =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    override fun serialize(encoder: Encoder, value: Map<String, LinkPreview>) =
        delegate.serialize(encoder, value)
}
