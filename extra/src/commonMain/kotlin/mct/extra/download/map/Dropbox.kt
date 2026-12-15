package mct.extra.download.map

import arrow.core.raise.context.Raise
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink

class Dropbox(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("dropbox.com", "dropboxusercontent.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "dropbox"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = Dropbox(config)
        override fun withoutConfig() = Dropbox()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val target = if (url.host.endsWith("dropboxusercontent.com")) url else dropboxDirect(url)
        logger.info { "Dropbox: $target" }
        stream(target, sink)
    }
}

internal fun dropboxDirect(url: Url): Url {
    val urlString = url.toString()
    if ("dl=1" in urlString || "raw=1" in urlString) return url
    val hash = urlString.indexOf('#')
    val base = if (hash >= 0) urlString.substring(0, hash) else urlString
    val fragment = if (hash >= 0) urlString.substring(hash) else ""
    return Url(
        when {
            '?' !in base -> "$base?dl=1"
            DROPBOX_DL_ZERO.containsMatchIn(base) -> DROPBOX_DL_ZERO_REPLACE.replace(base, "$1dl=1")
            else -> "$base&dl=1"
        } + fragment
    )
}

private val DROPBOX_DL_ZERO = Regex2("""[?&]dl=0""")
private val DROPBOX_DL_ZERO_REPLACE = Regex2("""([?&])dl=0""")
