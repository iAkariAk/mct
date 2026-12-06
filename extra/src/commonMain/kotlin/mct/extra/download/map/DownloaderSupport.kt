package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.either
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.okio.asKotlinxIoRawSink
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import mct.Logger
import mct.extra.FAKE_UA
import mct.util.Regex2
import okio.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

@Serializable
@SerialName("_none")
data object NoConfig : MapDownloaderConfig

internal sealed interface SiteError : MapDownloaderError {
    data class Http(val url: Url, val code: Int) : SiteError {
        override val message = "HTTP $code: $url"
    }

    data class Missing(val url: Url, val what: String) : SiteError {
        override val message = "$what not found: $url"
    }

    data class Unsupported(val url: Url, val reason: String) : SiteError {
        override val message = "$url: $reason"
    }

    data class Network(val url: Url, val reason: String) : SiteError {
        override val message = "$url: $reason"
    }

    data class Prohibited(val url: Url, val reason: String) : SiteError {
        override val message = "$url: access blocked ($reason)"
    }

    data class Unavailable(val url: Url, val what: String) : SiteError {
        override val message = "$url: $what unavailable"
    }

    data class InvalidResponse(val url: Url, val what: String) : SiteError {
        override val message = "$url: invalid response ($what)"
    }

    // maybe be malformed url
    data class InvalidUrl(val raw: String, val reason: String) : SiteError {
        override val message = "$raw: invalid url ($reason)"
    }

    data class Failed(val reason: String) : SiteError {
        override val message = "download failed: $reason"
    }
}

internal val BROWSER_HEADERS = Headers.build {
    append(HttpHeaders.UserAgent, FAKE_UA)
    append(
        HttpHeaders.Accept,
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    )
    append(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
    append("Upgrade-Insecure-Requests", "1")
    append("Sec-Fetch-Dest", "document")
    append("Sec-Fetch-Mode", "navigate")
    append("Sec-Fetch-Site", "none")
    append("Sec-Fetch-User", "?1")
}

internal val FILE_HEADERS = Headers.build {
    append(HttpHeaders.UserAgent, FAKE_UA)
    append(HttpHeaders.Accept, "*/*")
}

context(_: Raise<MapDownloaderError>)
internal suspend fun <T> guarded(url: Url, block: suspend () -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val reason = buildString {
            e::class.simpleName?.let { append(it); append(": ") }
            append(e.message ?: "request failed")
        }
        raise(SiteError.Network(url, reason))
    }

context(_: Raise<MapDownloaderError>)
internal fun urlOf(raw: String): Url = try {
    Url(raw)
} catch (_: Exception) {
    raise(SiteError.InvalidUrl(raw, "malformed url"))
}

context(_: Raise<MapDownloaderError>)
internal fun parseJson(url: Url, text: String): JsonElement =
    try {
        Json.parseToJsonElement(text)
    } catch (e: SerializationException) {
        raise(SiteError.InvalidResponse(url, "invalid json, ${e.message}"))
    }


private val ANTIBOT_MARKERS = listOf(
    "just a moment",
    "_cf_chl_opt",
    "cf-chl-",
    "attention required",
    "cf-mitigated"
)

private suspend fun statusError(url: Url, response: HttpResponse): SiteError {
    val code = response.status.value
    val body = try {
        response.bodyAsText().lowercase()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        ""
    }
    val challenge = response.headers["cf-mitigated"]?.equals("challenge", true) == true ||
            ANTIBOT_MARKERS.any { it in body }
    if (code == 401 || code == 403 || code == 429 || challenge) {
        return SiteError.Prohibited(url, "HTTP $code")
    }
    return SiteError.Http(url, code)
}

context(_: Raise<MapDownloaderError>)
internal suspend fun ensureSuccess(url: Url, response: HttpResponse) {
    if (response.status.isSuccess()) {
        ensure(response.headers["cf-mitigated"]?.equals("challenge", true) != true) {
            SiteError.Prohibited(url, "HTTP ${response.status.value}: challenge")
        }
        return
    }
    raise(statusError(url, response))
}

internal interface DownloadAttempt {
    val url: Url

    context(_: Raise<MapDownloaderError>, _: Logger)
    suspend fun download(sink: Sink)
}

internal class UrlDownloadAttempt(
    private val downloader: MapDownloader<*>,
    private val configs: MapDownloaderConfigSet,
    override val url: Url
) : DownloadAttempt {
    context(_: Raise<MapDownloaderError>, _: Logger)
    override suspend fun download(sink: Sink) = downloader.download(configs, url, sink)
}

internal class StreamDownloadAttempt(
    override val url: Url,
    private val referer: Url? = null
) : DownloadAttempt {
    context(_: Raise<MapDownloaderError>, _: Logger)
    override suspend fun download(sink: Sink) = stream(url, sink, referer)
}

context(_: Raise<MapDownloaderError>, logger: Logger)
internal suspend fun firstDownloadSuccess(sink: Sink, attempts: List<DownloadAttempt>) {
    var lastError: MapDownloaderError? = null
    val fs = FileSystem.SYSTEM
    for ([index, attempt] in attempts.withIndex()) {
        val now = Clock.System.now()
        val temp = FileSystem.SYSTEM_TEMPORARY_DIRECTORY /
                "mct-${now.epochSeconds}-${now.nanosecondsOfSecond}.tmp"
        try {
            val result = either {
                guarded(attempt.url) {
                    fs.sink(temp).use { attempt.download(it) }
                }
            }
            result.fold(
                {
                    lastError = it
                    logger.warning {
                        "Download candidate ${index + 1}/${attempts.size} failed: ${it.message}"
                    }
                },
                {
                    guarded(attempt.url) {
                        fs.source(temp).use { source -> source.buffer().readAll(sink) }
                    }
                    return
                }
            )
        } finally {
            val _ = runCatching { fs.delete(temp, mustExist = false) }
        }
    }
    raise(lastError ?: SiteError.Failed("no candidate succeeded"))
}

context(_: Raise<MapDownloaderError>)
internal suspend fun fetchPageWithUrl(url: Url, referer: Url? = null): Pair<Url, String> {
    val response = guarded(url) {
        MapDownloader.globalHttpClient.get(url) {
            headers { appendAll(BROWSER_HEADERS) }
            if (referer != null) header(HttpHeaders.Referrer, referer.toString())
        }
    }
    ensureSuccess(url, response)
    val body = guarded(url) { response.bodyAsText() }
    return response.request.url to body
}

context(_: Raise<MapDownloaderError>)
internal suspend fun fetchPage(url: Url, referer: Url? = null): String =
    fetchPageWithUrl(url, referer).second

context(_: Raise<MapDownloaderError>)
internal suspend fun postForm(
    url: Url,
    form: Map<String, String>,
    referer: Url? = null
): String {
    val parameters = Parameters.build {
        form.forEach { [name, value] -> append(name, value) }
    }
    val response = guarded(url) {
        MapDownloader.globalHttpClient.post(url) {
            headers { appendAll(BROWSER_HEADERS) }
            header("X-Requested-With", "XMLHttpRequest")
            if (referer != null) header(HttpHeaders.Referrer, referer.toString())
            setBody(FormDataContent(parameters))
        }
    }
    ensureSuccess(url, response)
    return guarded(url) { response.bodyAsText() }
}

context(_: Raise<MapDownloaderError>)
internal suspend fun postJson(url: Url, body: String): JsonElement {
    val response = guarded(url) {
        MapDownloader.globalHttpClient.post(url) {
            setBody(TextContent(body, ContentType.Application.Json))
        }
    }
    ensureSuccess(url, response)
    return parseJson(url, guarded(url) { response.bodyAsText() })
}

context(_: Raise<MapDownloaderError>)
internal suspend fun redirectTarget(
    url: Url,
    method: HttpMethod = HttpMethod.Head
): Pair<Url, HttpStatusCode> = guarded(url) {
    MapDownloader.globalHttpClient.prepareRequest(url) {
        this.method = method
        headers { appendAll(BROWSER_HEADERS) }
    }.execute { response ->
        response.request.url to response.status
    }
}

context(_: Raise<MapDownloaderError>)
internal suspend fun stream(url: Url, sink: Sink, referer: Url? = null) {
    guarded(url) {
        MapDownloader.globalHttpClient.prepareRequest(url) {
            headers { appendAll(FILE_HEADERS) }
            if (referer != null) header(HttpHeaders.Referrer, referer.toString())
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = 60_000
            }
        }.execute { response ->
            ensureSuccess(url, response)
            val contentType = response.headers[HttpHeaders.ContentType]
                ?.substringBefore(';')?.trim()?.lowercase()
            ensure(contentType != "text/html") { SiteError.Prohibited(url, "server returned HTML instead of a file") }
            response.bodyAsChannel().readTo(sink.asKotlinxIoRawSink())
        }
    }
}

private class RedirectChain(val urls: MutableSet<Url>) :
    AbstractCoroutineContextElement(RedirectChain) {
    companion object Key : CoroutineContext.Key<RedirectChain>
}

context(_: Raise<MapDownloaderError>, logger: Logger)
internal suspend fun follow(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
    logger.debug { "Follow: $url" }
    val chain = currentCoroutineContext()[RedirectChain]?.urls ?: mutableSetOf()
    ensure(chain.add(url)) { SiteError.InvalidUrl(url.toString(), "redirect loop") }
    val downloader = MapDownloader.create(url, configs)
        ?: raise(SiteError.Unsupported(url, "no matching downloader"))
    withContext(RedirectChain(chain)) {
        downloader.download(configs, url, sink)
    }
}

internal fun firstGroup(value: CharSequence, pattern: Regex2): String? =
    pattern.find(value)?.groupValues?.get(1)

internal fun allGroups(value: CharSequence, pattern: Regex2): List<String> =
    pattern.findAll(value).map { it.groupValues[1] }.toList()

private val HTML_DECIMAL_ENTITY = Regex2("""&#(\d+);""")
private val HTML_HEX_ENTITY = Regex2("""&#x([0-9a-fA-F]+);""")

internal fun unescapeHtml(value: String): String {
    var result = value
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
    result = HTML_DECIMAL_ENTITY.replace(result) { match ->
        match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
    }
    return HTML_HEX_ENTITY.replace(result) { match ->
        match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
    }
}

internal fun percentDecode(input: String): String {
    val bytes = ArrayList<Byte>(input.length)
    var index = 0
    while (index < input.length) {
        val char = input[index]
        if (char == '%' && index + 2 < input.length) {
            val byte = input.substring(index + 1, index + 3).toIntOrNull(16)
            if (byte != null) {
                bytes += byte.toByte()
                index += 3
                continue
            }
        }
        if (char == '+') {
            bytes += 0x20
            index++
            continue
        }
        val text = if (char.isHighSurrogate() && index + 1 < input.length) {
            input.substring(index, index + 2)
        } else {
            char.toString()
        }
        text.encodeToByteArray().forEach { bytes += it }
        index += text.length
    }
    return bytes.toByteArray().decodeToString()
}

@Suppress("HttpUrlsUsage")
internal fun absoluteUrl(base: Url, path: String): Url {
    if (path.startsWith("http://") || path.startsWith("https://")) return Url(path)
    if (path.startsWith("//")) return Url("https:$path")
    val origin = buildString {
        append(base.protocol.name)
        append("://")
        append(base.host)
        if (base.specifiedPort != 0 && base.specifiedPort != base.protocol.defaultPort) {
            append(':')
            append(base.specifiedPort)
        }
    }
    return Url(
        if (path.startsWith("/")) {
            origin + path
        } else {
            val directory = base.encodedPath.substringBeforeLast('/', "")
            "$origin$directory/$path"
        }
    )
}

internal fun isArchiveName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z") ||
            lower.endsWith(".mcworld")
}

internal fun isResourceName(name: String): Boolean {
    val lower = name.lowercase()
    return "resource" in lower || lower.startsWith("rp") || "datapack" in lower
}

internal fun isMapName(name: String): Boolean {
    if (isResourceName(name)) return false
    val lower = name.lowercase()
    return "map" in lower || "world" in lower
}

