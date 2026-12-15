package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import okio.Sink

class ClosedSite(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("steamcommunity.com", "discord.com", "minecraft.net")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "closed"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = ClosedSite(config)
        override fun withoutConfig() = ClosedSite()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val reason = when {
            "steamcommunity.com" in url.host -> "steam workshop requires the steam client"
            "discord.com" in url.host -> "discord messages require login"
            else -> "minecraft marketplace content is paid and not downloadable"
        }
        logger.warning { "Blocked site: $reason" }
        raise(SiteError.Prohibited(url, reason))
    }
}
