package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.http.*
import mct.Logger
import okio.Sink

class ShortLink(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("tinyurl.com", "bit.ly", "t.co", "is.gd")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "shortlink"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = ShortLink(config)
        override fun withoutConfig() = ShortLink()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, logger: Logger)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val text = url.toString()
        var [target, status] = redirectTarget(url)
        if (status == HttpStatusCode.MethodNotAllowed || status == HttpStatusCode.Forbidden) {
            target = redirectTarget(url, HttpMethod.Get).first
        }
        if (target == url) raise(SiteError.Missing(url, "redirect"))
        logger.info { "ShortLink: $target" }
        follow(configs, target, sink)
    }
}
