package mct.extra.translator.api

import arrow.core.raise.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator

class AzureTranslation(
    subscriptionKey: String,
    region: String? = null,
    private val apiUrl: String = DEFAULT_API_URL,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.BatchTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Azure),
    targetLanguage.toLanguageCode(EngineLanguage.Azure)
) {
    private val subscriptionKey = subscriptionKey.trim()
    private val region = region?.trim()?.takeIf(String::isNotEmpty)

    companion {
        private const val DEFAULT_API_URL = "https://api.cognitive.microsofttranslator.com"
        private const val MAX_CHARS_PER_REQUEST = 50_000
        private const val MAX_ITEMS_PER_REQUEST = 1_000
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

    override fun close() = client.close()

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    override suspend fun translateWithoutRetry(texts: List<String>): List<String> {
        ensure(subscriptionKey.isNotBlank()) { ApiTranslationError.MissingApiKey }
        return texts.chunked(MAX_ITEMS_PER_REQUEST).flatMap { chunk ->
            translateByChunks(MAX_CHARS_PER_REQUEST, 1, { translateChunk(it) }, chunk)
        }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateChunk(texts: List<String>): List<String> {
        val body = buildJsonArray {
            texts.forEach { text ->
                add(buildJsonObject { put("Text", text) })
            }
        }
        val response = client.requestTranslation {
            post("${apiUrl.trimEnd('/')}/translate") {
                parameter("api-version", "3.0")
                from?.let { parameter("from", it) }
                parameter("to", to)
                parameter("textType", "plain")
                header("Ocp-Apim-Subscription-Key", subscriptionKey)
                region?.let { header("Ocp-Apim-Subscription-Region", it) }
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val textBody = response.bodyAsText()
        val results = runCatching { Json.parseToJsonElement(textBody).jsonArray }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(textBody))
        ensure(results.size == texts.size) { ApiTranslationError.InvalidResponse(textBody) }
        return results.map { item ->
            item.jsonObject["translations"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(textBody))
        }
    }
}
