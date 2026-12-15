package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.ensure
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink

class CtmRepository(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("ctmrepository.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "ctmrepository"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = CtmRepository(config)
        override fun withoutConfig() = CtmRepository()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        if ("index.php" !in urlString && "action=" !in urlString) {
            return stream(url, sink)
        }
        val html = fetchPage(url)
        val links = parseCtmRepository(html)
        ensure(links.isNotEmpty()) { SiteError.Missing(url, "map_dl link") }
        logger.debug { "CTMRepository: ${links.size} files" }
        firstDownloadSuccess(sink, links.take(3).map { StreamDownloadAttempt(it, url) })
    }
}

internal fun parseCtmRepository(html: String): List<Url> =
    allGroups(html, CTM_MAP_DL)
        .mapNotNull { runCatching { absoluteUrl(Url("https://ctmrepository.com"), it) }.getOrNull() }

private val CTM_MAP_DL = Regex2("""href="(/map_dl/[^"]+\.(?:zip|rar|7z))"""", RegexOption.IGNORE_CASE)
