package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import okio.Sink

class GetUploader(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("getuploader.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "getuploader"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = GetUploader(config)
        override fun withoutConfig() = GetUploader()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val html = fetchPage(url)
        val token = parseGetUploaderToken(html)
            ?: raise(SiteError.Missing(url, "token"))
        val response = postForm(url, mapOf("token" to token, "yes" to "ダウンロード"), referer = url)
        val direct = parseMetaRefresh(response)
            ?: raise(SiteError.Missing(url, "refresh url"))
        logger.info { "GetUploader: $direct" }
        stream(direct, sink, referer = url)
    }
}

internal fun parseGetUploaderToken(html: String): String? =
    Ksoup.parse(html).selectFirst("[name=token]")?.attr("value")

internal fun parseMetaRefresh(html: String): Url? {
    val document = Ksoup.parse(html)
    val meta = document.select("meta[http-equiv]").firstOrNull {
        it.attr("http-equiv").equals("refresh", ignoreCase = true)
    }
    val content = meta?.attr("content")
    if (content != null) {
        val marker = content.indexOf("URL=", ignoreCase = true)
        if (marker >= 0) {
            val url = content.substring(marker + 4)
            if (url.isNotBlank()) {
                runCatching { Url(unescapeHtml(url)) }.getOrNull()?.let { return it }
            }
        }
    }
    val href = document.select("a[href]")
        .map { it.attr("href") }
        .firstOrNull { it.startsWith("https://downloadx.getuploader.com/") }
        ?: return null
    return runCatching { Url(unescapeHtml(href)) }.getOrNull()
}
