package sunny.app.sb.vapo.storage

import kotlin.enums.EnumEntries
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Reading files of a newer app version (inbox/vapo-app#140): one value this version does not know must not make the
 * rest of the file unreadable. Every file is read strictly first (VapoJson). Only when that fails, it is read again
 * with TolerantJson, and the user is told that something was left out. The serializers here know both ways.
 *
 * Workflow steps are handled apart from that, see StepSerializer.
 */

/**
 * Like [VapoJson], but an unknown enum value or a `null` where none is allowed becomes the default of the field.
 * The serializers of this file recognize it ([isTolerant]) and leave out or replace what they cannot read.
 */
val TolerantJson: Json = Json(VapoJson) { coerceInputValues = true }

private val Decoder.isTolerant: Boolean get() = this is JsonDecoder && json.configuration.coerceInputValues

/** An enum without a default of its own: when reading tolerantly, an unknown value becomes [fallback]. */
open class EnumWithFallback<E : Enum<E>>(name: String, private val entries: EnumEntries<E>, private val fallback: E) : KSerializer<E> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): E {
        val name = decoder.decodeString()
        return entries.firstOrNull { it.name == name }
            ?: if (decoder.isTolerant) fallback else throw SerializationException("unknown value $name")
    }
}

/** A list that, when reading tolerantly, leaves out the entries that cannot be read. */
class TolerantList<T>(private val element: KSerializer<T>) : KSerializer<List<T>> {
    private val plain = ListSerializer(element)
    override val descriptor: SerialDescriptor = plain.descriptor

    override fun serialize(encoder: Encoder, value: List<T>) = plain.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<T> {
        if (!decoder.isTolerant)
            return plain.deserialize(decoder)
        val json = (decoder as JsonDecoder).json
        // One entry at a time: the curves of a backup would not fit into memory as one JSON tree
        return decoder.decodeStructure(descriptor) {
            buildList {
                while (true) {
                    val index = decodeElementIndex(descriptor)
                    if (index == CompositeDecoder.DECODE_DONE)
                        break
                    val entry = decodeSerializableElement(descriptor, index, JsonElement.serializer())
                    json.readOrNull { decodeFromJsonElement(element, entry) }?.let { add(it) }
                }
            }
        }
    }
}

/** Like [TolerantList], for a set. */
class TolerantSet<T>(element: KSerializer<T>) : KSerializer<Set<T>> {
    private val list = TolerantList(element)
    private val plain = SetSerializer(element)
    override val descriptor: SerialDescriptor = plain.descriptor

    override fun serialize(encoder: Encoder, value: Set<T>) = plain.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): Set<T> = list.deserialize(decoder).toSet()
}

/** An object whose fields all have a default: when reading tolerantly, a field that cannot be read takes it. */
open class FieldByField<T : Any>(private val plain: KSerializer<T>) : KSerializer<T> {
    final override val descriptor: SerialDescriptor = plain.descriptor

    /** Throws a [SerializationException] when the strict reading must not accept [fields] although they can be read. */
    protected open fun check(fields: JsonObject) = Unit

    final override fun serialize(encoder: Encoder, value: T) = plain.serialize(encoder, value)

    final override fun deserialize(decoder: Decoder): T {
        if (decoder !is JsonDecoder)
            return plain.deserialize(decoder)
        val fields = decoder.decodeJsonElement() as? JsonObject ?: throw SerializationException("no object")
        val json = decoder.json
        if (!decoder.isTolerant) {
            check(fields)
            return json.decodeFromJsonElement(plain, fields)
        }
        val readable = fields.filter { (name, value) -> json.readOrNull { decodeFromJsonElement(plain, JsonObject(mapOf(name to value))) } != null }
        return json.decodeFromJsonElement(plain, JsonObject(readable))
    }
}

@Suppress("SwallowedException") // leaving out what cannot be read is the point here
private fun <T : Any> Json.readOrNull(read: Json.() -> T?): T? = try {
    read()
} catch (e: IllegalArgumentException) {
    null
}
