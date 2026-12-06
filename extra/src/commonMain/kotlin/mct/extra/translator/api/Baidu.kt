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

class BaiduTranslation(
    appId: String,
    appKey: String,
    private val apiUrl: String = DEFAULT_API_URL,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.BatchTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Baidu),
    targetLanguage.toLanguageCode(EngineLanguage.Baidu)
) {
    private val appId = appId.trim()
    private val appKey = appKey.trim()

    companion {
        private const val DEFAULT_API_URL = "https://fanyi-api.baidu.com/api/trans/vip/translate"
        private const val MAX_CHARS_PER_REQUEST = 1_800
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
        ensure(appId.isNotBlank() && appKey.isNotBlank()) { ApiTranslationError.MissingApiKey }
        val result = arrayOfNulls<String>(texts.size)
        val pending = mutableListOf<Int>()

        suspend fun flush() {
            if (pending.isEmpty()) return
            val translated = translateLines(pending.map { texts[it] })
            pending.forEachIndexed { index, textIndex -> result[textIndex] = translated[index] }
            pending.clear()
        }

        for (index in texts.indices) {
            val text = texts[index]
            if ('\n' in text) {
                flush()
                result[index] = translateLines(text.split('\n')).joinToString("\n")
            } else {
                pending += index
            }
        }
        flush()
        return result.map { it ?: raise(ApiTranslationError.InvalidResponse("missing translation result")) }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateLines(lines: List<String>): List<String> {
        val result = MutableList(lines.size) { "" }
        val indices = lines.indices.filter { lines[it].isNotEmpty() }
        if (indices.isEmpty()) return result
        val translated = translateByChunks(
            MAX_CHARS_PER_REQUEST,
            1,
            { translateWithoutRetryForChunk(it) },
            indices.map { lines[it] }
        )
        indices.forEachIndexed { index, lineIndex -> result[lineIndex] = translated[index] }
        return result
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateWithoutRetryForChunk(texts: List<String>): List<String> {
        val q = texts.joinToString("\n")
        val salt = Clock.System.now().toEpochMilliseconds().toString()
        val sign = "$appId$q$salt$appKey".encodeUtf8().md5().toByteArray().toHexString()
        val response = client.requestTranslation {
            post(apiUrl) {
                contentType(ContentType.Application.FormUrlEncoded)
                setBody(FormDataContent(Parameters.build {
                    append("appid", appId)
                    append("from", from ?: "auto")
                    append("to", to)
                    append("salt", salt)
                    append("sign", sign)
                    append("q", q)
                }))
            }
        }
        val text = response.bodyAsText()
        val body = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(text))
        val errorCode = body["error_code"]?.jsonPrimitive?.intOrNull
        if (errorCode != null && errorCode != 0) {
            val message = "Baidu translate error $errorCode: $text"
            when (errorCode) {
                52003, 54001 -> raise(ApiTranslationError.InvalidApiKey(message))
                58000, 90107 -> raise(ApiTranslationError.Prohibited(message))
                else -> raise(ApiTranslationError.ApiError(errorCode.toString(), message))
            }
        }
        val results = body["trans_result"]?.jsonArray
            ?: raise(ApiTranslationError.InvalidResponse(text))
        ensure(results.size == texts.size) { ApiTranslationError.InvalidResponse(text) }
        return results.map { item ->
            item.jsonObject["dst"]?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(text))
        }
    }
}
