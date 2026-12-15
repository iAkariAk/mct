package mct.command

import arrow.core.NonEmptyList
import arrow.core.raise.context.Raise
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import mct.MCTError
import mct.MCTPattern
import mct.model.patch.FormatKind
import mct.model.patch.SnbtSyntaxKind
import mct.serializer.IntRangeSerializable
import mct.util.toRegex2
import org.intellij.lang.annotations.Language

typealias ExtractPatternSet = Map<String, List<CommandExtractPattern>>

operator fun ExtractPatternSet.plus(other: ExtractPatternSet): ExtractPatternSet {
    val result = this.toMutableMap()
    for ((key, value) in other) {
        result[key] = result[key]?.let { value + it } ?: value
    }
    return result
}

@Serializable
data class CommandExtractPattern(
    val command: String,
    @SerialName("pre")
    val preCondition: PreCondition,
    val selector: IndexSelector,
    @SerialName("post")
    val postCondition: PostCondition,
)

fun interface PreCondition {
    fun matches(command: MCCommand): Boolean

    companion object {
        @Serializable
        @SerialName("any")
        data object Any : PreCondition {
            override fun matches(command: MCCommand) = true
        }


        @Serializable
        @SerialName("and")
        data class And(val conditions: List<PreCondition>) : PreCondition {
            override fun matches(command: MCCommand) = conditions.all { it.matches(command) }
        }

        @Serializable
        @SerialName("or")
        data class Or(val conditions: List<PreCondition>) : PreCondition {
            override fun matches(command: MCCommand) = conditions.any { it.matches(command) }
        }

        @Serializable
        @SerialName("none")
        data class None(val conditions: List<PreCondition>) : PreCondition {
            override fun matches(command: MCCommand) = conditions.none { it.matches(command) }
        }

        @Serializable
        @SerialName("with_size")
        data class WithSize(val size: Int, val strict: Boolean = false) : PreCondition {
            override fun matches(command: MCCommand) =
                if (strict) size == command.args.size else size <= command.args.size
        }

        @Serializable
        @SerialName("with_size_in")
        data class WithSizeIn(val range: IntRangeSerializable) : PreCondition {
            override fun matches(command: MCCommand) = command.args.size in range
        }

        @Serializable
        @SerialName("regex")
        data class Regex(@field:Language("RegExp") val regex: String) : PreCondition {
            private val _regex by lazy { regex.toRegex2() }
            override fun matches(command: MCCommand) = _regex.containsMatchIn(command.raw)
        }
    }
}

sealed interface IndexSelectError : MCTError {
    data class Parse(
        val raw: String,
        val reason: String,
        val exception: Exception? = null
    ) : IndexSelectError {
        constructor(raw: String, exception: Exception) : this(raw, exception.message ?: "<null>", exception)

        override val message =
            if (exception != null) "When parsing $raw: ${exception.stackTraceToString()}" else "When parsing $raw: get $reason"
    }

    data class IllegalInput(
        val require: String,
        val input: String
    ) : IndexSelectError {
        override val message = "Require $require, but the input isn't $require: `$input`"
    }
}


sealed interface SelectResult {
    data class Entire(val syntax: SnbtSyntaxKind? = null, val format: FormatKind) : SelectResult {
        companion object {
            val EntirePlainString = Entire(null, PlainStr)
            val EntireJsonString = Entire(null, JsonStr)
            val EntireSnbtString = Entire(null, SnbtStr)
        }
    }

    data class Portions(val portions: NonEmptyList<StringIndicesWithSyntaxFormat>) : SelectResult

    data object None : SelectResult
}

private inline fun revPos(argsSize: Int, pos: Int) = -(argsSize - pos + 1)

@Serializable
sealed interface IndexSelector {

    /**
     * when [position] is 0, select all args;
     * using negative -n represents the nth from the end;
     */
    @Serializable
    @SerialName("greedy")
    data class Greedy(val position: Int) : IndexSelector {
        fun normalizePosition(argsSize: Int) = if (position >= 0) position else argsSize + position + 1
    }

    /**
     * [positions] key: using negative -n represents the nth from the end; value: `null` is to select the entire
     */
    @Serializable
    @SerialName("non_greedy")
    data class NonGreedy(
        val positions: Map<Int, ArgSelection?>,
    ) : IndexSelector {
        // 1-based index
        fun matches(argsSize: Int, pos: Int): Boolean {
            check(pos != 0) {
                "Should use 1-based instead of 0-based"
            }

            return argsSize >= pos && (pos in positions || revPos(argsSize, pos) in positions)
        }

        // select parts of the entire arg, and extract field if selection is as to snbt
        context(_: Raise<IndexSelectError>)
        fun select(
            argsSize: Int,
            pos: Int,
            pattern: MCTPattern?,
            arg: MCCommand.Arg,
        ): SelectResult {
            check(pos != 0) {
                "Should use 1-based instead of 0-based"
            }

            val selection = positions[pos] ?: positions[revPos(argsSize, pos)]
            return selection?.select(pattern, arg) ?: SelectResult.Entire.EntirePlainString
        }
    }
}

fun interface PostCondition {
    fun matches(command: MCCommand, arg: MCCommand.Arg): Boolean

    companion object {
        @Serializable
        @SerialName("any")
        data object Any : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg) = true
        }

        @Serializable
        @SerialName("and")
        data class And(val conditions: List<PostCondition>) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg) = conditions.all { it.matches(command, arg) }
        }

        @Serializable
        @SerialName("or")
        data class Or(val conditions: List<PostCondition>) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg) = conditions.any { it.matches(command, arg) }
        }

        @Serializable
        @SerialName("none")
        data class None(val conditions: List<PostCondition>) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg) = conditions.none { it.matches(command, arg) }
        }


        @Serializable
        @SerialName("at")
        data class At(val position: Int, val condition: PostCondition) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg): Boolean {
                val index = if (position < 0) command.args.size + position + 1 else position
                return command.getOrNull(index)?.let { condition.matches(command, it) } ?: false
            }
        }

        @Serializable
        @SerialName("regex")
        data class MatchRegex(val regex: String) : PostCondition {
            private val _regex by lazy { regex.toRegex2() }
            override fun matches(command: MCCommand, arg: MCCommand.Arg): Boolean =
                _regex.containsMatchIn(arg.content)
        }

        @Serializable
        @SerialName("contain")
        data class Contain(val content: String) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg): Boolean =
                content in arg.content
        }

        @Serializable
        @SerialName("equal")
        data class Equal(val content: String) : PostCondition {
            override fun matches(command: MCCommand, arg: MCCommand.Arg): Boolean =
                content == arg.content
        }

        internal interface Builtin : PostCondition {
            val comment: String
        }
    }
}

val CommandPatternModule = SerializersModule {
    polymorphic(PreCondition::class) {
        subclass(PreCondition.Companion.Any::class)
        subclass(PreCondition.Companion.And::class)
        subclass(PreCondition.Companion.Or::class)
        subclass(PreCondition.Companion.None::class)
        subclass(PreCondition.Companion.WithSize::class)
        subclass(PreCondition.Companion.WithSizeIn::class)
        subclass(PreCondition.Companion.Regex::class)
    }

    polymorphic(IndexSelector::class) {
        subclass(IndexSelector.Greedy::class)
        subclass(IndexSelector.NonGreedy::class)
    }


    polymorphic(PostCondition::class) {
        subclass(PostCondition.Companion.Any::class)
        subclass(PostCondition.Companion.And::class)
        subclass(PostCondition.Companion.Or::class)
        subclass(PostCondition.Companion.None::class)
        subclass(PostCondition.Companion.At::class)
        subclass(PostCondition.Companion.MatchRegex::class)
        subclass(PostCondition.Companion.Contain::class)
        subclass(PostCondition.Companion.Equal::class)

        polymorphicDefaultSerializer(PostCondition::class) { BuiltinSerializer }
    }
}

private object BuiltinSerializer : SerializationStrategy<Any> {
    override val descriptor = PrimitiveSerialDescriptor("mct.command.PostCondition.Buitlin", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Any) {
        require(value is PostCondition.Companion.Builtin)
        encoder.encodeString("Builtin(${value.comment})")
    }
}