package mct.extra.download.map

import arrow.core.raise.context.Raise
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import okio.Sink

class DirectFile(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf(
            "maps.ctmrepository.com",
            "files.playmonumenta.com",
            "cdn.discordapp.com",
            "mediafilez.forgecdn.net",
            "objects.githubusercontent.com",
            "downloadx.getuploader.com"
        )
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "direct"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = DirectFile(config)
        override fun withoutConfig() = DirectFile()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        logger.info { "Direct: $url" }
        stream(url, sink)
    }
}
