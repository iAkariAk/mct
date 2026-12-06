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
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Clock
import kotlin.uuid.Uuid

class YoudaoTranslation(
    appId: String,
    appKey: String,
    private val apiUrl: String = DEFAULT_API_URL,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.BatchTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Youdao),
    targetLanguage.toLanguageCode(EngineLanguage.Youdao)
) {
    private val appId = appId.trim()
    private val appKey = appKey.trim()

    companion {
        private const val DEFAULT_API_URL = "https://openapi.youdao.com/v2/api"
        private const val MAX_CHARS_PER_REQUEST = 5_000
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
        if (appId.isBlank() || appKey.isBlank()) raise(ApiTranslationError.MissingApiKey)
        return translateByChunks(MAX_CHARS_PER_REQUEST, 1, { translateChunk(it) }, texts)
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateChunk(texts: List<String>): List<String> {
        val salt = Uuid.random().toHexDashString()
        val curtime = (Clock.System.now().toEpochMilliseconds() / 1000).toString()
        val input = texts.joinToString("")
        val qInSign = if (input.length <= 20) input else "${input.take(10)}${input.length}${input.takeLast(10)}"
        val sign = "$appId$qInSign$salt$curtime$appKey".encodeUtf8().sha256().toByteArray().toHexString()
        val response = client.requestTranslation {
            post(apiUrl) {
                contentType(ContentType.Application.FormUrlEncoded)
                setBody(FormDataContent(Parameters.build {
                    texts.forEach { append("q", it) }
                    append("from", from ?: "auto")
                    append("to", to)
                    append("appKey", appId)
                    append("salt", salt)
                    append("sign", sign)
                    append("signType", "v3")
                    append("curtime", curtime)
                }))
            }
        }
        val textBody = response.bodyAsText()
        val body = runCatching { Json.parseToJsonElement(textBody).jsonObject }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(textBody))
        val errorCode = body["errorCode"]?.jsonPrimitive?.intOrNull ?: -1
        if (errorCode != 0) {
            val message = "Youdao translate error $errorCode: $textBody"
            when (errorCode) {
                108, 111, 202 -> raise(ApiTranslationError.InvalidApiKey(message))
                203 -> raise(ApiTranslationError.Prohibited(message))
                else -> raise(ApiTranslationError.ApiError(errorCode.toString(), message))
            }
        }
        ensure(body["errorIndex"]?.jsonArray?.isNotEmpty() != true) { ApiTranslationError.InvalidResponse(textBody) }
        val results = body["translateResults"]?.jsonArray ?: raise(ApiTranslationError.InvalidResponse(textBody))
        ensure(results.size == texts.size) { ApiTranslationError.InvalidResponse(textBody) }
        val byQuery = mutableMapOf<String, ArrayDeque<String>>()
        for (item in results) {
            val result = item.jsonObject
            val query = result["query"]?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(textBody))
            val translation = result["translation"]?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(textBody))
            byQuery.getOrPut(query) { ArrayDeque() }.addLast(translation)
        }
        return texts.map { text ->
            val queue = byQuery[text]
            val translation = if (queue != null && queue.isNotEmpty()) queue.removeFirst() else null
            translation ?: raise(ApiTranslationError.InvalidResponse(textBody))
        }
    }
}
