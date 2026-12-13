package mct.extra.translator.api

import arrow.core.raise.Raise
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator
import mct.util.Regex2
import mct.util.destructured
import kotlin.time.Clock

class MicrosoftTranslation(
    maxRetry: Int = Translator.MAX_RETRY_COUNT, sourceLanguage: String?, targetLanguage: String
) : TranslationApi.SingleTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Microsoft),
    targetLanguage.toLanguageCode(EngineLanguage.Microsoft)
) {
    companion {
        private const val BING_ORIGIN = "https://www.bing.com"
        private const val BING_TRANSLATOR_URL = "$BING_ORIGIN/translator"
        private const val BING_TRANSLATE_PATH = "/ttranslatev3"
        private const val EXPIRY_SAFETY_MARGIN_MS = 60_000L
        private const val MAX_CHARS_PER_REQUEST = 1_000
        private val WHITESPACE_REGEX = Regex2("[ \u3000\n\r\t\\s]+")
        private val PUNCTUATION_REGEX = Regex2("([?.,;:!]( +))|([、。！（），．：；？][ 　]?)")
        private val SPACE_REGEX = Regex2(" ")
        private val ABUSE_PREVENTION_REGEX =
            Regex2("params_AbusePreventionHelper\\s*=\\s*\\[\\s*(\\d+)\\s*,\\s*\"([^\"]+)\"\\s*,\\s*(\\d+)\\s*]")
        private val IG_REGEX = Regex2("IG\\s*:\\s*\"([A-Fa-f0-9]+)\"")
        private val IID_REGEX = Regex2("data-iid\\s*=\\s*\"([^\"]+)\"")
    }

    private data class Authentication(
        val ig: String,
        val iid: String,
        val key: String,
        val token: String,
        val translateUrl: String,
        val expiresAt: Long
    )

    private val client = HttpClient {
        expectSuccess = true
        defaultRequest {
            header(HttpHeaders.UserAgent, FAKE_UA)
        }
        install(HttpRedirect) {
            checkHttpMethod = false
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 600_000
            requestTimeoutMillis = 600_000
        }
    }

    private val authMutex = Mutex()
    private var authentication: Authentication? = null

    override fun close() = client.close()

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    override suspend fun translateWithoutRetry(text: String): String {
        val chunks = if (text.length <= MAX_CHARS_PER_REQUEST) listOf(text) else text.splitSentence()
        if (chunks.isEmpty()) return text
        val auth = authentication()
        val translations = coroutineScope {
            chunks.map { chunk -> async { translateChunk(chunk, auth) } }.awaitAll()
        }
        val boundarySpaces = computeBoundarySpaces(text, chunks)
        return buildString {
            translations.forEachIndexed { index, translation ->
                if (index > 0 && boundarySpaces[index - 1]) append(' ')
                append(translation)
            }
        }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateChunk(text: String, auth: Authentication): String {
        translateChunkOnce(text, auth)?.let { return it }
        authMutex.withLock { authentication = null }
        val refreshed = authentication()
        return translateChunkOnce(text, refreshed)
            ?: raise(ApiTranslationError.Prohibited("Bing Translator rejected the translation request"))
    }

    context(_: Raise<ApiTranslationError>)
    private suspend fun translateChunkOnce(text: String, auth: Authentication): String? {
        val response = client.requestTranslation {
            post(auth.translateUrl) {
                parameter("isVertical", "1")
                parameter("IG", auth.ig)
                parameter("IID", auth.iid)
                contentType(ContentType.Application.FormUrlEncoded)
                setBody(FormDataContent(Parameters.build {
                    append("text", text)
                    append("fromLang", from.takeUnless { it.isNullOrBlank() || it == "auto" } ?: "auto-detect")
                    append("to", to)
                    append("token", auth.token)
                    append("key", auth.key)
                }))
            }
        }
        val textBody = response.bodyAsText()
        val body = runCatching { Json.parseToJsonElement(textBody).jsonArray.firstOrNull()?.jsonObject }.getOrNull()
            ?: return null
        return body["translations"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
    }

    context(_: Raise<ApiTranslationError>)
    private suspend fun authentication(): Authentication = authMutex.withLock {
        val cached = authentication
        if (cached != null && Clock.System.now().toEpochMilliseconds() < cached.expiresAt) {
            return cached
        }
        val response = client.requestTranslation {
            get(BING_TRANSLATOR_URL) {
                accept(ContentType.Text.Html)
            }
        }
        val html = response.bodyAsText()
        val abuse = ABUSE_PREVENTION_REGEX.find(html)
            ?: raise(
                ApiTranslationError.Prohibited(
                    "Bing Translator page did not provide AbusePreventionHelper"
                )
            )
        val ig = IG_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: raise(ApiTranslationError.Prohibited("Bing Translator page did not provide IG"))
        val iid = IID_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: raise(ApiTranslationError.Prohibited("Bing Translator page did not provide IID"))
        val [key, token, ttl] = abuse.destructured
        val fetched = Authentication(
            ig = ig,
            iid = iid,
            key = key,
            token = token,
            translateUrl = "${response.request.url.origin()}$BING_TRANSLATE_PATH",
            expiresAt = Clock.System.now()
                .toEpochMilliseconds() + (ttl.toLong() - EXPIRY_SAFETY_MARGIN_MS).coerceAtLeast(0)
        )
        authentication = fetched
        fetched
    }

    private fun Url.origin(): String = buildString {
        append(protocol.name)
        append("://")
        append(host)
        if (specifiedPort != 0 && specifiedPort != protocol.defaultPort) {
            append(':')
            append(specifiedPort)
        }
    }

    private fun String.splitSentence(): List<String> {
        if (isBlank()) return emptyList()
        val optimized = WHITESPACE_REGEX.replace(this, " ")
        if (optimized.length <= MAX_CHARS_PER_REQUEST) return listOf(optimized)
        val result = ArrayList<String>()
        optimized.appendSentenceChunks(result, PUNCTUATION_REGEX) { sentence ->
            sentence.appendSentenceChunks(result, SPACE_REGEX) { part ->
                part.splitByLengthTo(result)
            }
        }
        return result
    }

    private inline fun String.appendSentenceChunks(
        destination: MutableList<String>, splitRegex: Regex2, crossinline reSplit: (String) -> Unit
    ) {
        val builder = StringBuilder()
        for (sentence in splitBy(splitRegex)) {
            val merged = (builder.toString() + sentence).trim()
            if (merged.length <= MAX_CHARS_PER_REQUEST) {
                builder.append(sentence)
            } else {
                if (builder.isNotBlank()) {
                    destination += builder.trim().toString()
                    builder.setLength(0)
                }
                val trimmed = sentence.trim()
                if (trimmed.length <= MAX_CHARS_PER_REQUEST) {
                    builder.setLength(0)
                    builder.append(sentence)
                } else {
                    reSplit(trimmed)
                }
            }
        }
        if (builder.isNotBlank()) destination += builder.trim().toString()
    }

    private fun String.splitBy(regex: Regex2): List<String> {
        val splits = mutableListOf<String>()
        var currentIndex = 0
        for (match in regex.findAll(this)) {
            val index = match.range.last + 1
            if (index > currentIndex) splits += substring(currentIndex, index)
            currentIndex = index
        }
        if (length > currentIndex) splits += substring(currentIndex)
        return splits
    }

    private fun String.splitByLengthTo(destination: MutableList<String>) {
        var index = 0
        while (index < length) {
            val end = minOf(index + MAX_CHARS_PER_REQUEST, length)
            destination += substring(index, end)
            index = end
        }
    }

    private fun computeBoundarySpaces(text: String, chunks: List<String>): BooleanArray {
        if (chunks.size < 2) return BooleanArray(0)
        val optimized = WHITESPACE_REGEX.replace(text, " ")
        val spaces = BooleanArray(chunks.size - 1)
        var start = 0
        for (index in 1 until chunks.size) {
            val found = optimized.indexOf(chunks[index], startIndex = start)
            if (found < 0) continue
            spaces[index - 1] = found > 0 && optimized[found - 1] == ' '
            start = found + chunks[index].length
        }
        return spaces
    }
}
