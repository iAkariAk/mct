package mct.util.formatir

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlinx.serialization.json.JsonNull.isString
import mct.command.MCCommandJson
import mct.model.patch.FormatKind
import mct.model.patch.FormatKind.Nbt
import mct.serializer.Snbt
import mct.serializer.asNbtListUnsafe
import mct.util.StandardJson
import mct.util.decodeFromString
import net.benwoodworth.knbt.*

sealed interface IRConverter<T> {
    fun encodeToIR(element: T): IRElement
    fun decodeFromIR(element: IRElement): T
}

@Serializable(IRElementSerializer::class)
sealed interface IRElement {
    companion object
}

@Serializable(IRByteSerializer::class)
data class IRByte(val value: Byte) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRShortSerializer::class)
data class IRShort(val value: Short) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRIntSerializer::class)
data class IRInt(val value: Int) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRLongSerializer::class)
data class IRLong(val value: Long) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRFloatSerializer::class)
data class IRFloat(val value: Float) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRDoubleSerializer::class)
data class IRDouble(val value: Double) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRBooleanSerializer::class)
data class IRBoolean(val value: Boolean) : IRElement {
    override fun toString() = value.toString()
}

@Serializable(IRStringSerializer::class)
data class IRString(val value: String) : IRElement {
    override fun toString() = value
}

@Serializable(IRObjectSerializer::class)
data class IRObject(val value: Map<String, IRElement>) : IRElement, Map<String, IRElement> by value {
    override fun toString() = value.toString()
}

@Serializable(IRListSerializer::class)
data class IRList(val value: List<IRElement>) : IRElement, List<IRElement> by value {
    constructor(vararg element: IRElement) : this(listOf(*element))

    override fun toString() = value.toString()
}

data object IRNull : IRElement {
    override fun toString() = "null"
}

@Suppress("UnusedReceiverParameter")
companion fun IRElement.decodeFromString(format: FormatKind, str: String): IRElement = when (format) {
    JsonStr, JsonObj -> MCCommandJson.decodeFromString<JsonElement>(str).toIR()
    SnbtStr, Nbt -> Snbt.decodeFromString<NbtTag>(str).toIR()
    PlainStr -> error("PlainStr isn't a decodable format")
}

fun IRElement.encodeToString(format: FormatKind) = when (format) {
    JsonStr, JsonObj -> StandardJson.encodeToString(toJsonElement())
    SnbtStr, Nbt -> Snbt.encodeToString(toNbtTag())
    PlainStr -> error("PlainStr isn't a encodable format")
}

fun IRElement.toJsonElement() = JsonIRConverter.decodeFromIR(this)
fun JsonElement.toIR() = JsonIRConverter.encodeToIR(this)
fun IRElement.toNbtTag() = NbtTagIRConverter.decodeFromIR(this)
fun NbtTag.toIR() = NbtTagIRConverter.encodeToIR(this)

object JsonIRConverter : IRConverter<JsonElement> {
    override fun encodeToIR(element: JsonElement): IRElement = when (element) {
        is JsonArray -> IRList(element.map(::encodeToIR))
        is JsonObject -> IRObject(element.mapValues { encodeToIR(it.value) })
        JsonNull -> IRNull // JsonNull is subtype of JsonPrimitive, thus which should be above next
        is JsonPrimitive -> {
            if (isString) return IRString(element.content)
            element.longOrNull?.let(::IRLong) ?: element.intOrNull?.let(::IRInt)
            ?: element.doubleOrNull?.let(::IRDouble) ?: element.floatOrNull?.let(::IRFloat)
            ?: element.booleanOrNull?.let(::IRBoolean) ?: element.contentOrNull?.let(::IRString)!!
        }
    }

    override fun decodeFromIR(element: IRElement): JsonElement = when (element) {
        is IRBoolean -> JsonPrimitive(element.value)
        is IRDouble -> JsonPrimitive(element.value)
        is IRFloat -> JsonPrimitive(element.value)
        is IRByte -> JsonPrimitive(element.value)
        is IRShort -> JsonPrimitive(element.value)
        is IRInt -> JsonPrimitive(element.value)
        is IRLong -> JsonPrimitive(element.value)
        is IRString -> JsonPrimitive(element.value)
        is IRObject -> JsonObject(element.value.mapValues { decodeFromIR(it.value) })
        is IRList -> JsonArray(element.value.map(::decodeFromIR))
        IRNull -> JsonNull
    }
}

object NbtTagIRConverter : IRConverter<NbtTag> {
    override fun encodeToIR(element: NbtTag): IRElement = when (element) {
        is NbtByte -> IRByte(element.value)
        is NbtShort -> IRShort(element.value)
        is NbtInt -> IRInt(element.value)
        is NbtLong -> IRLong(element.value)
        is NbtFloat -> IRFloat(element.value)
        is NbtDouble -> IRDouble(element.value)
        is NbtString -> IRString(element.value)
        is NbtList<*> -> IRList(element.map(::encodeToIR))
        is NbtCompound -> IRObject(element.mapValues { encodeToIR(it.value) })
        is NbtLongArray -> IRList(element.map(::IRLong))
        is NbtByteArray -> IRList(element.map(::IRByte))
        is NbtIntArray -> IRList(element.map(::IRInt))
    }

    override fun decodeFromIR(element: IRElement): NbtTag = when (element) {
        is IRBoolean -> NbtByte(if (element.value) 1 else 0)
        is IRFloat -> NbtFloat(element.value)
        is IRDouble -> NbtDouble(element.value)
        is IRByte -> NbtByte(element.value)
        is IRShort -> NbtShort(element.value)
        is IRInt -> NbtInt(element.value)
        is IRLong -> NbtLong(element.value)
        is IRString -> NbtString(element.value)
        is IRList -> element.value.map(::decodeFromIR).asNbtListUnsafe()
        is IRObject -> NbtCompound(element.value.mapValues { decodeFromIR(it.value) })
        IRNull -> error("null is not allowed in NBT")
    }
}