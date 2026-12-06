package mct.extra.translator.api

import arrow.core.raise.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator

class GoogleTranslation(
    apiKey: String = DEFAULT_API_KEY,
    private val apiUrl: String = DEFAULT_API_URL,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.SingleTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Google),
    targetLanguage.toLanguageCode(EngineLanguage.Google)
) {
    private val apiKey = apiKey.trim().ifEmpty { DEFAULT_API_KEY }

    companion {
        private const val DEFAULT_API_URL = "https://translate-pa.googleapis.com"
        private const val DEFAULT_API_KEY = "AIzaSyDLEeFI5OtFBwYBIoK_jj5m32rZK5CkCXA"
        private const val TRANSLATE_PATH = "/v1/translate"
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
    override suspend fun translateWithoutRetry(text: String): String {
        ensure(apiKey.isNotBlank()) { ApiTranslationError.MissingApiKey }
        val response = client.requestTranslation {
            get("${apiUrl.trimEnd('/')}$TRANSLATE_PATH") {
                parameter("params.client", "gtx")
                parameter("query.text", text)
                parameter("query.source_language", from ?: "auto")
                parameter("query.target_language", to)
                parameter("query.display_language", "en")
                parameter("key", apiKey)
                parameter("data_types", "TRANSLATION")
            }
        }
        val textBody = response.bodyAsText()
        val body = runCatching { Json.parseToJsonElement(textBody).jsonObject }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(textBody))
        return body["translation"]?.jsonPrimitive?.content
            ?: raise(ApiTranslationError.InvalidResponse(textBody))
    }
}
