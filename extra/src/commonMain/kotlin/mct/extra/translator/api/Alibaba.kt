package mct.extra.translator.api

import arrow.core.raise.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.datetime.*
import kotlinx.datetime.format.char
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.time.Clock

class AlibabaTranslation(
    accessKeyId: String,
    accessKeySecret: String,
    maxRetry: Int = Translator.MAX_RETRY_COUNT,
    sourceLanguage: String?,
    targetLanguage: String
) : TranslationApi.BatchTranslation(
    maxRetry,
    sourceLanguage.toSourceLanguageCode(EngineLanguage.Alibaba),
    targetLanguage.toLanguageCode(EngineLanguage.Alibaba)
) {
    private val accessKeyId = accessKeyId.trim()
    private val accessKeySecret = accessKeySecret.trim()

    companion {
        private const val API_HOST = "mt.aliyuncs.com"
        private const val API_VERSION = "2018-10-12"
        private const val ACTION_BATCH = "GetBatchTranslate"
        private const val ACTION_SINGLE = "TranslateGeneral"
        private const val SIGNATURE_ALGORITHM = "ACS3-HMAC-SHA256"
        private const val MAX_BATCH_ITEMS = 50
        private const val MAX_BATCH_CHARS = 8_000
        private const val MAX_BATCH_ITEM_CHARS = 1_000
        private val DATE_TIME_FORMAT = LocalDateTime.Format {
            date(LocalDate.Formats.ISO)
            char('T')
            hour()
            char(':')
            minute()
            char(':')
            second()
            char('Z')
        }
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
        ensure(accessKeyId.isNotBlank() && accessKeySecret.isNotBlank()) { ApiTranslationError.MissingApiKey }
        val results = arrayOfNulls<String>(texts.size)
        val batchIndices = mutableListOf<Int>()
        val batchTexts = mutableListOf<String>()
        texts.forEachIndexed { index, text ->
            if (text.length <= MAX_BATCH_ITEM_CHARS) {
                batchIndices += index
                batchTexts += text
            } else {
                results[index] = translateSingle(text)
            }
        }
        var offset = 0
        for (chunk in batchTexts.chunked(MAX_BATCH_ITEMS)) {
            val translated = translateByChunks(MAX_BATCH_CHARS, 1, { translateBatchChunk(it) }, chunk)
            translated.forEachIndexed { index, value -> results[batchIndices[offset + index]] = value }
            offset += chunk.size
        }
        return results.map { it ?: raise(ApiTranslationError.InvalidResponse("missing translation result")) }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateBatchChunk(texts: List<String>): List<String> {
        val sourceText = buildJsonObject {
            texts.forEachIndexed { index, text -> put(index.toString(), text) }
        }.toString()
        val body = request(
            ACTION_BATCH, listOf(
                "SourceText" to sourceText,
                "SourceLanguage" to (from ?: "auto"),
                "TargetLanguage" to to,
                "FormatType" to "text",
                "Scene" to "general",
                "ApiType" to "translate_standard"
            )
        )
        val code = body["Code"]?.jsonPrimitive?.content
        val bodyText = body.toString()
        if (code != "200") fail(code, bodyText)
        val items = body["TranslatedList"]?.jsonArray
            ?: raise(ApiTranslationError.InvalidResponse(bodyText))
        val translated = arrayOfNulls<String>(texts.size)
        for (item in items) {
            val result = item.jsonObject
            val index = result["index"]?.jsonPrimitive?.content?.toIntOrNull()
                ?: raise(ApiTranslationError.InvalidResponse(bodyText))
            val itemCode = result["code"]?.jsonPrimitive?.content
            if (itemCode != "200") raise(ApiTranslationError.ApiError(itemCode, item.toString()))
            translated[index] = result["translated"]?.jsonPrimitive?.content
                ?: raise(ApiTranslationError.InvalidResponse(bodyText))
        }
        return translated.map { value ->
            value ?: raise(ApiTranslationError.InvalidResponse(bodyText))
        }
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun translateSingle(text: String): String {
        val body = request(
            ACTION_SINGLE, listOf(
                "SourceText" to text,
                "SourceLanguage" to (from ?: "auto"),
                "TargetLanguage" to to,
                "FormatType" to "text",
                "Scene" to "general"
            )
        )
        if (body.isEmpty()) return text
        val code = body["Code"]?.jsonPrimitive?.content
        if (code != "200") fail(code, body.toString())
        return body["Data"]?.jsonObject?.get("Translated")?.jsonPrimitive?.content?.takeIf(String::isNotEmpty) ?: text
    }

    context(_: Raise<ApiTranslationError>, _: LoggerHolder)
    private suspend fun request(action: String, fields: List<Pair<String, String>>): JsonObject {
        val form = Parameters.build {
            fields.forEach { [key, value] -> append(key, value) }
        }
        val payload = form.formUrlEncode()
        val payloadHash = payload.encodeUtf8().sha256().toByteArray().toHexString()

        val headers = listOf(
            "host" to API_HOST,
            "content-type" to "application/x-www-form-urlencoded",
            "x-acs-action" to action,
            "x-acs-content-sha256" to payloadHash,
            "x-acs-date" to utcDateTime(),
            "x-acs-signature-nonce" to Random.nextBytes(16).toHexString(),
            "x-acs-version" to API_VERSION
        ).sortedBy { [key, _] -> key }
        val signedHeaders = headers.joinToString(";") { [key, _] -> key }
        val canonicalHeaders = headers.joinToString("") { [key, value] -> "$key:$value\n" }
        val canonicalRequest = "POST\n/\n\n$canonicalHeaders\n$signedHeaders\n$payloadHash"
        val signature = "$SIGNATURE_ALGORITHM\n${canonicalRequest.encodeUtf8().sha256().toByteArray().toHexString()}"
            .encodeUtf8()
            .hmacSha256(accessKeySecret.encodeUtf8())
            .toByteArray()
            .toHexString()

        val response = client.requestTranslation {
            post("https://$API_HOST/") {
                contentType(ContentType.Application.FormUrlEncoded)
                headers.forEach { [key, value] -> if (key != "host" && key != "content-type") header(key, value) }
                header(
                    HttpHeaders.Authorization,
                    "$SIGNATURE_ALGORITHM Credential=$accessKeyId,SignedHeaders=$signedHeaders,Signature=$signature"
                )
                setBody(payload)
            }
        }
        val text = response.bodyAsText()
        return runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: raise(ApiTranslationError.InvalidResponse(text))
    }

    context(_: Raise<ApiTranslationError>)
    private fun fail(code: String?, body: String): Nothing {
        val message = "Alibaba translate error $code: $body"
        ensure(code?.toIntOrNull() != 10009) { ApiTranslationError.Prohibited(message) }
        raise(ApiTranslationError.ApiError(code, message))
    }


    private fun utcDateTime(): String =
        Clock.System.now().toLocalDateTime(TimeZone.UTC).format(DATE_TIME_FORMAT)
}
