package mct.extra.translator.api

import arrow.core.raise.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator

class DeeplTranslation(
    authKey: String,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.BatchTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.DeeplSource),
    targetLanguage.toLanguageCode(EngineLanguage.DeeplTarget)
) {
    private val authKey = authKey.trim()

    companion {
        private const val FREE_API_URL = "https://api-free.deepl.com"
        private const val PRO_API_URL = "https://api.deepl.com"
        private const val MAX_TEXTS_PER_REQUEST = 50
        private const val MAX_CHARS_PER_REQUEST = 10_000
    }

    private val client = HttpClient {
        expectSuccess = true
        defaultRequest {
            header(HttpHeaders.UserAgent, FAKE_UA)
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 600_000
            requestTimeoutMillis = 600_000
        }
    }

    private val apiUrl get() = if (authKey.endsWith(":fx")) FREE_API_URL else PRO_API_URL

    override fun close() = client.close()

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    override suspend fun translateWithoutRetry(texts: List<String>): List<String> {
        ensure(authKey.isNotBlank()) { ApiTranslationError.MissingApiKey }
        return texts.chunked(MAX_TEXTS_PER_REQUEST).flatMap { chunk ->
            translateByChunks(MAX_CHARS_PER_REQUEST, 1, { translateWithoutRetryForChunk(it) }, chunk)
        }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateWithoutRetryForChunk(texts: List<String>): List<String> {
        val response = client.requestTranslation {
            post("$apiUrl/v2/translate") {
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.Authorization, "DeepL-Auth-Key $authKey")
                setBody(FormDataContent(Parameters.build {
                    from?.let { append("source_lang", it) }
                    append("target_lang", to)
                    texts.forEach { append("text", it) }
                }))
            }
        }
        val text = response.bodyAsText()
        val body = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(text))
        val translations = body["translations"]?.jsonArray
            ?: raise(ApiTranslationError.InvalidResponse(text))
        ensure(translations.size == texts.size) {
            ApiTranslationError.InvalidResponse(text)
        }
        return translations.map { item ->
            item.jsonObject["text"]?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(text))
        }
    }
}
