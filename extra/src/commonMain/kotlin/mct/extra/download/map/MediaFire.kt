package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.either
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.ByteString.Companion.decodeBase64
import okio.Sink

class MediaFire(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("mediafire.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "mediafire"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = MediaFire(config)
        override fun withoutConfig() = MediaFire()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        val host = url.host
        if (host != "mediafire.com" && host != "www.mediafire.com" && !host.startsWith("app.")) {
            return stream(url, sink)
        }
        if ("/folder/" in urlString || host.startsWith("app.")) {
            return downloadFolder(url, sink)
        }
        val [finalUrl, html] = fetchPageWithUrl(url)
        ensure("download_repair.php" !in finalUrl.toString()) {
            SiteError.Prohibited(
                url,
                "mediafire anti-bot redirect"
            )
        }
        val direct = parseMediaFire(html)
        if (direct == null) {
            val lower = html.lowercase()
            ensure(!("recaptcha" in lower || html.length < 40000)) {
                SiteError.Prohibited(
                    url,
                    "MediaFire anti-bot page; reduce concurrency and retry"
                )
            }
            raise(SiteError.Missing(url, "download link"))
        }
        logger.info { "MediaFire: direct $direct" }
        stream(direct, sink, referer = url)
    }

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    private suspend fun downloadFolder(url: Url, sink: Sink) {
        val key = firstGroup(url.toString(), MEDIAFIRE_FOLDER_KEY)
            ?: raise(SiteError.Missing(url, "folder key"))
        val api = Url(
            "https://www.mediafire.com/api/1.5/folder/get_content.php" +
                    "?folder_key=$key&content_type=files&response_format=json"
        )
        val files = parseJson(api, fetchPage(api))
            .jsonObject["response"]?.jsonObject
            ?.get("folder_content")?.jsonObject
            ?.get("files")?.jsonArray
            .orEmpty()
        val links = files.mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val name = entry["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val link = entry["links"]?.jsonObject
                ?.get("normal_download")?.jsonPrimitive?.contentOrNull
                ?.let { runCatching { Url(it) }.getOrNull() }
                ?: return@mapNotNull null
            name to link
        }.sortedByDescending { [name, _] ->
            when {
                isMapName(name) -> 2
                !isResourceName(name) -> 1
                else -> 0
            }
        }
        ensure(links.isNotEmpty()) { SiteError.Missing(url, "folder files") }
        logger.debug { "MediaFire: folder has ${links.size} files" }
        val directs = mutableListOf<Pair<Url, Url>>()
        for ([_, link] in links.take(6)) {
            val html = either { fetchPage(link) }.getOrNull() ?: continue
            val direct = parseMediaFire(html) ?: continue
            directs += direct to link
        }
        ensure(directs.isNotEmpty()) { SiteError.Missing(url, "download link") }
        val attempts: List<DownloadAttempt> = directs.map { [direct, link] ->
            StreamDownloadAttempt(direct, link)
        }
        firstDownloadSuccess(sink, attempts)
    }
}

internal fun parseMediaFire(html: String): Url? {
    val document = Ksoup.parse(html)
    val direct = document.selectFirst("#downloadButton[href]")?.attr("href")
        ?: document.selectFirst(".input.popsok[href]")?.attr("href")
        ?: document.selectFirst("[class*=download_link][href]")?.attr("href")
    if (!direct.isNullOrBlank()) return runCatching { Url(direct) }.getOrNull()
    document.selectFirst("[data-scrambled-url]")?.attr("data-scrambled-url")?.let { scrambled ->
        scrambled.decodeBase64()?.utf8()?.let { return runCatching { Url(it) }.getOrNull() }
    }
    val href = document.select("a[href]")
        .map { it.attr("href") }
        .firstOrNull { it.startsWith("https://download") && "mediafire.com/" in it }
        ?: return null
    return runCatching { Url(href) }.getOrNull()
}

private val MEDIAFIRE_FOLDER_KEY = Regex2("""/folder/([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE)
