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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator

class AjaxGoogleTranslation(
    private val apiUrl: String = DEFAULT_API_URL,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.SingleTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.AjaxGoogle),
    targetLanguage.toLanguageCode(EngineLanguage.AjaxGoogle)
) {
    companion object {
        private const val DEFAULT_API_URL = "https://translate.googleapis.com"
        private const val TRANSLATE_PATH = "/translate_a/single"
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
        val response = client.requestTranslation {
            get("${apiUrl.trimEnd('/')}$TRANSLATE_PATH") {
                parameter("client", "gtx")
                parameter("sl", from ?: "auto")
                parameter("tl", to)
                parameter("hl", to)
                parameter("dt", "t")
                parameter("ie", "UTF-8")
                parameter("oe", "UTF-8")
                parameter("otf", "1")
                parameter("tk", "xxxx")
                parameter("q", text)
            }
        }
        val textBody = response.bodyAsText()
        val sentences =
            runCatching { Json.parseToJsonElement(textBody).jsonArray.firstOrNull()?.jsonArray }.getOrNull() ?: raise(
                ApiTranslationError.InvalidResponse(textBody)
            )
        val translated = sentences.joinToString("") { sentence ->
            sentence.jsonArray.firstOrNull()?.jsonPrimitive?.contentOrNull ?: ""
        }
        ensure(translated.isNotEmpty()) { ApiTranslationError.InvalidResponse(textBody) }
        return translated
    }
}
