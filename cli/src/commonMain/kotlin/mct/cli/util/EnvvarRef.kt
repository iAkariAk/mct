package mct.cli.util

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import mct.cli.panic
import mct.util.envvar

fun String.evaluateEnvvar(): String = if (startsWith('@')) {
    val name = substring(1)
    envvar(name) ?: panic("Envvar $name don't exist.")
} else this

typealias EnvvarString = @Serializable(EnvvarStringSerializer::class) Lazy<String>

private class EnvvarRef(val raw: String) : Lazy<String> by lazy({ raw.evaluateEnvvar() })

fun Lazy<String>.literal(): String = (this as? EnvvarRef)?.raw ?: value

object EnvvarStringSerializer : KSerializer<Lazy<String>> {
    override val descriptor = PrimitiveSerialDescriptor("mct.cli.util.EnvvarString", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Lazy<String>) {
        encoder.encodeString(value.value)
    }

    override fun deserialize(decoder: Decoder): Lazy<String> = EnvvarRef(decoder.decodeString())
}