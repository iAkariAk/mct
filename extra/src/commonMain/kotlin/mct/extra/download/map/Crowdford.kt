package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.http.*
import mct.Logger
import mct.util.Regex2
import okio.Sink

class Crowdford(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("crowdford.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "crowdford"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = "/maps/" in url.encodedPath
        override fun withConfig(config: NoConfig) = Crowdford(config)
        override fun withoutConfig() = Crowdford()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, logger: Logger)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val text = url.toString()
        val html = fetchPage(url)
        val id = parseCrowdfordId(html)
            ?: raise(SiteError.Missing(url, "map id"))
        logger.debug { "Crowdford: id=$id" }
        val body = postForm(
            Url("https://www.crowdford.com/content/maps/get.php"),
            mapOf("id" to id, "info" to "download"),
            referer = url
        )
        val direct = body.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (!direct.startsWith("http")) {
            raise(SiteError.InvalidResponse(url, "get.php returned $direct"))
        }
        stream(urlOf(direct), sink, referer = url)
    }
}

internal fun parseCrowdfordId(html: String): String? =
    firstGroup(html, CROWDFORD_ID)

private val CROWDFORD_ID = Regex2("""redirectDownload\((\d+)\)""", RegexOption.IGNORE_CASE)
