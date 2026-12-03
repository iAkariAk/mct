package mct.extra.ai.translator

import arrow.core.Option
import arrow.core.raise.Raise
import arrow.core.raise.context.raise
import arrow.fx.coroutines.parMap
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.utils.io.*
import kotlinx.coroutines.flow.*
import kotlinx.schema.json.serializers.toJsonElements
import kotlinx.serialization.json.*
import mct.Env
import mct.LoggerHolder
import mct.command.getTargetSelectorName
import mct.command.isTargetSelector
import mct.extra.ai.chunkedBy
import mct.logger
import mct.model.patch.FormatKind
import mct.model.patch.FormatKind.PlainStr
import mct.model.patch.inferSyntaxKind
import mct.model.patch.quoted
import mct.model.patch.unquoted
import mct.model.text.*
import mct.util.StringIndices
import mct.util.formatir.IRElement
import mct.util.formatir.decodeFromString
import mct.util.formatir.encodeToString
import mct.util.unreachable

sealed interface ApiTranslationError : TranslationError {
    data class RetryTooMuch(val maxRetry: Int, val exceptions: List<Exception>) : ApiTranslationError {
        override val message =
            "Retry too much, exceeding max retry $maxRetry; Exceptions: ${exceptions.joinToString("\n---\n") { it.message ?: "<null>" }}"
    }
}

private suspend inline fun translateByChunks(
    threshold: Int,
    concurrency: Int,
    crossinline translate: suspend (List<String>) -> List<String>,
    text: List<String>
): List<String> {
    return text.chunkedBy(
        String::length,
        threshold,
        { it }
    ).asFlow().flatMapMerge(concurrency) { subtexts ->
        flow {
            emitAll(translate(subtexts).asFlow())
        }
    }.toList()
}


sealed class TranslationApi(protected val maxRetry: Int, val from: String?, val to: String) : AutoCloseable {
    abstract class SingleTranslation(maxRetry: Int, from: String?, to: String) : TranslationApi(maxRetry, from, to) {
        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        abstract suspend fun translateWithoutRetry(text: String): String

        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        suspend fun translate(text: String): String = retryWhenExceptionThrown { translateWithoutRetry(text) }

    }

    abstract class BatchTranslation(maxRetry: Int, sourceLanguage: String?, targetLanguage: String) :
        TranslationApi(maxRetry, sourceLanguage, targetLanguage) {
        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        abstract suspend fun translateWithoutRetry(texts: List<String>): List<String>

        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        suspend fun translate(texts: List<String>): List<String> =
            retryWhenExceptionThrown { translateWithoutRetry(texts) }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    internal inline fun <R> retryWhenExceptionThrown(
        action: () -> R,
    ): R {
        val exceptions = mutableListOf<Exception>()
        repeat(maxRetry) {
            try {
                return action()
            } catch (e: Exception) {
                if (e is CancellationException) {
                    throw e
                }
                logger.error { "Retry because ${e.message}" }
                exceptions.add(e)
            }
        }
        raise(ApiTranslationError.RetryTooMuch(maxRetry, exceptions))
    }
}

object TranslationApis {
    // https://github.com/xxnuo/MTranServer/blob/main/API.md
    class MTranServerTranslation(
        val apiUrl: String,
        private val token: String? = null,
        private val concurrency: Int = 1,
        maxRetry: Int = Translator.MAX_RETRY_COUNT,
        sourceLanguage: String?,
        targetLanguage: String
    ) : TranslationApi.BatchTranslation(maxRetry, sourceLanguage, targetLanguage) {
        companion object {
            private const val MTRANS_THRESHOLD = 1 shl 20 // 1MB
        }

        private val client = HttpClient {
            defaultRequest {
                token?.let {
                    headers.append("Authorization", "Bearer $token")
                }
            }
            install(ContentNegotiation) {
                json()
            }

            install(HttpTimeout) {
                connectTimeoutMillis = 6_000_000
                requestTimeoutMillis = 6_000_000
                connectTimeoutMillis = 6_000_000
            }
        }

        override fun close() = client.close()

        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        override suspend fun translateWithoutRetry(texts: List<String>): List<String> =
            translateByChunks(MTRANS_THRESHOLD, concurrency, { translateWithoutRetryForChunk(it) }, texts)

        context(_: Raise<ApiTranslationError>, _: LoggerHolder)
        private suspend fun translateWithoutRetryForChunk(texts: List<String>): List<String> {
            val response = client.post("$apiUrl/translate/batch") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("from", JsonPrimitive(from ?: "auto"))
                    put("to", JsonPrimitive(to))
                    put("texts", JsonArray(texts.toJsonElements()))
                    put("html", JsonPrimitive(false))
                })
            }
            val responseBody = response.body<JsonObject>()
            return responseBody["results"]!!.jsonArray.map { it.jsonPrimitive.content }
        }
    }
}

context(_: Raise<ApiTranslationError>, _: LoggerHolder)
suspend fun TranslationApi.translate(texts: List<String>): List<String> = when (this) {
    is TranslationApi.BatchTranslation -> translate(texts)
    is TranslationApi.SingleTranslation -> texts.parMap { translate(it) }
}

class ApiTranslator(private val api: TranslationApi, override val env: Env) : Translator {
    override val terms = mutableMapOf<String, String>() // unused

    context(_: Raise<TranslationError>)
    override suspend fun translate(
        format: FormatKind,
        sources: List<String>,
        onCancel: (List<TranslationResult>) -> Unit
    ): List<TranslationResult> {
        val trim = sources.trimComponents(format)

        val expendedSizes = IntArray(sources.size)
        val translatableTexts = trim.flatMapIndexed { index, trim ->
            when (trim) {
                is Untranslatable -> emptyList()
                is Failure -> {
                    expendedSizes[index] = 1
                    listOf(trim.original)
                }

                is Success -> {
                    val expended = trim.texts
                    expendedSizes[index] = expended.size
                    expended
                }
            }
        }
        val translatedTranslatableTexts = api.translate(translatableTexts)
        val translated = MutableList<TranslationResult>(sources.size) { Untranslated }
        var expendedIndex = 0
        for (index in sources.indices) {
            val windowSize = expendedSizes[index]
            if (windowSize > 0) {
                val trim = trim[index]
                when (trim) {
                    is Untranslatable -> unreachable
                    is Failure -> {
                        check(windowSize == 1)
                        val text = translatedTranslatableTexts[expendedIndex]
                        translated[index] = TranslationResult.Translated(text)
                    }

                    is Success -> {
                        val texts = translatedTranslatableTexts.subList(expendedIndex, expendedIndex + windowSize)
                        var cursor = 0
                        val translatedComponent = trim.component.transformText {
                            texts[cursor++]
                        }
                        val encodedComponent = when (format) {
                            PlainStr -> unreachable
                            else -> translatedComponent.toIR().encodeToString(format)
                        }
                        translated[index] = TranslationResult.Translated(encodedComponent)

                    }
                }
                expendedIndex += windowSize
            }
        }
        return translated
    }

    override fun close() = api.close()
}

internal fun List<String>.trimComponents(format: FormatKind): List<ComponentTrim> =
    map { it.trimComponent(format) }

internal fun String.trimComponent(format: FormatKind): ComponentTrim {
    val raw = this
    val component = Option.catch {
        when (format) {
            PlainStr -> null
            else -> IRElement.decodeFromString(format, raw)
        }?.decodeToCompound()
    }.getOrNull() ?: return ComponentTrim.Failure(raw)
    if (!component.hasHumbleReadableText()) return ComponentTrim.Untranslatable(raw)
    val texts = component.flattenText()
    return ComponentTrim.Success(component, format, texts)
}

internal sealed interface ComponentTrim {
    data class Success(
        val component: TextComponent<*>,
        val format: FormatKind,
        val texts: List<String>
    ) : ComponentTrim {
        init {
            check(format != PlainStr)
        }
    }

    data class Failure(val original: String) : ComponentTrim
    data class Untranslatable(val original: String) : ComponentTrim
}


private fun TextComponent<*>.flattenText() = mutableListOf<String>().also(::flattenTextTo)

private fun TextComponent.Score.getHumbleReadableNameOrNull(): StringIndices? =
    score.name.takeIf(String::isTargetSelector)
        ?.getTargetSelectorName()?.takeIf { it.content.isHumbleReadableText() }

private fun TextComponent<*>.flattenTextTo(result: MutableList<String>) {
    when (this) {
        is ManyTextComponent -> {
            components.forEach { component ->
                component.flattenTextTo(result)
            }
        }

        is SingleTextComponent<*> -> {
            when (this) {
                is TextComponent.Plain -> result.add(text)
                is TextComponent.Translatable -> fallback?.let { result.add(it) }
                is TextComponent.Score -> getHumbleReadableNameOrNull()?.let { name ->
                    val syntax = name.content.inferSyntaxKind()
                    val content = name.content.unquoted(syntax)
                    result.add(content)
                }

                else -> Unit
            }
            extra?.flattenTextTo(result)
        }
    }
}

private fun TextComponent<*>.transformText(transform: (text: String) -> String): TextComponent<*> = when (this) {
    is ManyTextComponent -> {
        components.map { component -> component.transformText(transform) }.let(::ManyTextComponent)
    }

    is SingleTextComponent<*> -> {
        when (this) {
            is TextComponent.Plain -> {
                copy().apply {
                    text = transform(text)
                    extra = extra?.transformText(transform)
                }
            }

            is TextComponent.Translatable -> {
                copy().apply {
                    fallback = fallback?.let(transform)
                    extra = extra?.transformText(transform)
                }
            }

            is TextComponent.Score -> getHumbleReadableNameOrNull()?.let { name ->
                val syntax = name.content.inferSyntaxKind()
                val content = name.content.unquoted(syntax)
                copy().apply {
                    score = score.copy(
                        name = transform(content).quoted(syntax)
                    )
                }
            } ?: this

            else -> {
                if (extra != null) copy().apply {
                    extra = extra?.transformText(transform)
                } else this
            }
        }
    }
}