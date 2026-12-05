package mct.extra.translator.api

import arrow.core.raise.Raise
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.schema.json.serializers.toJsonElements
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.extra.translator.ApiTranslationError
import mct.extra.translator.Translator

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
