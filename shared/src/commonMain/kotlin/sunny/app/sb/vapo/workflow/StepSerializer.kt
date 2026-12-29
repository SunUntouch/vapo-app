package sunny.app.sb.vapo.workflow

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.storage.VapoJson

/**
 * Reads and writes one [WorkflowStep]. A step that a newer app made in a way this version does not know becomes
 * [WorkflowStep.Unknown] and is written back unchanged (inbox/vapo-app#140): an unknown type, an unknown value
 * (e.g. a new heat mode), or an additional field that is in use. Leaving out such a field could change what the step
 * does to the heater or the pump. "In use" means other than null, false, 0 or empty, so a later version can add
 * a field to all steps without making every workflow unusable here.
 */
object StepSerializer : KSerializer<WorkflowStep> {
    private val known = WorkflowStep.serializer()
    override val descriptor: SerialDescriptor = SerialDescriptor("WorkflowStep", known.descriptor)

    override fun serialize(encoder: Encoder, value: WorkflowStep) =
        if (value is WorkflowStep.Unknown) encoder.encodeSerializableValue(JsonObject.serializer(), value.json)
        else encoder.encodeSerializableValue(known, value)

    override fun deserialize(decoder: Decoder): WorkflowStep {
        val json = (decoder as JsonDecoder).decodeJsonElement() as? JsonObject ?: throw SerializationException("a step is no object")
        val step = readKnown(json)
        return if (step == null || json.hasMoreThan(VapoJson.encodeToJsonElement(known, step))) WorkflowStep.Unknown(json) else step
    }

    @Suppress("SwallowedException") // the step is kept as it is
    private fun readKnown(json: JsonObject): WorkflowStep? = try {
        VapoJson.decodeFromJsonElement(known, json).takeIf { it !is WorkflowStep.Unknown }
    } catch (e: IllegalArgumentException) {
        null
    }

    /** This JSON holds a field in use that is missing in [read], what was understood of it. */
    private fun JsonElement.hasMoreThan(read: JsonElement?): Boolean = when (this) {
        is JsonObject -> any { (name, value) ->
            val understood = (read as? JsonObject)?.get(name)
            if (understood == null) value.isInUse else value.hasMoreThan(understood)
        }
        is JsonArray -> indices.any { get(it).hasMoreThan((read as? JsonArray)?.getOrNull(it)) }
        is JsonPrimitive -> false
    }

    private val JsonElement.isInUse: Boolean
        get() = when (this) {
            is JsonNull -> false
            is JsonPrimitive -> content !in UNUSED
            is JsonArray -> isNotEmpty()
            is JsonObject -> isNotEmpty()
        }

    private val UNUSED = setOf("", "false", "0", "0.0")
}
