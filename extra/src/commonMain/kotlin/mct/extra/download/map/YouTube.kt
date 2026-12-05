package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.http.*
import mct.Logger
import okio.Sink

class YouTube(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("youtube.com", "youtu.be")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "youtube"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = YouTube(config)
        override fun withoutConfig() = YouTube()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, logger: Logger)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val text = url.toString()
        val target = youtubeTarget(url)
            ?: raise(SiteError.Unsupported(url, "video page, not a download url"))
        if (target == url) raise(SiteError.Missing(url, "redirect"))
        logger.info { "YouTube: $target" }
        follow(configs, target, sink)
    }
}

internal fun youtubeTarget(url: Url): Url? {
    if ("/redirect" !in url.toString()) return null
    val target = url.parameters["q"] ?: return null
    return try {
        Url(target)
    } catch (_: Exception) {
        null
    }
}
