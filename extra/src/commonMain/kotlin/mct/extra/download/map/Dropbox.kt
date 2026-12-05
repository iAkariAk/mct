package mct.extra.download.map

import arrow.core.raise.context.Raise
import io.ktor.http.*
import mct.Logger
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

    context(_: Raise<MapDownloaderError>, logger: Logger)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val target = if (url.host.endsWith("dropboxusercontent.com")) url else dropboxDirect(url)
        logger.info { "Dropbox: $target" }
        stream(target, sink)
    }
}

internal fun dropboxDirect(url: Url): Url {
    val text = url.toString()
    if ("dl=1" in text || "raw=1" in text) return url
    val hash = text.indexOf('#')
    val base = if (hash >= 0) text.substring(0, hash) else text
    val fragment = if (hash >= 0) text.substring(hash) else ""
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
