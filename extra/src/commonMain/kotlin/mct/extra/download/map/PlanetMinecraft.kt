package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import mct.Logger
import mct.util.Regex2
import okio.Sink

class PlanetMinecraft(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("planetminecraft.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "planetminecraft"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = "/project/" in url.encodedPath
        override fun withConfig(config: NoConfig) = PlanetMinecraft(config)
        override fun withoutConfig() = PlanetMinecraft()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, logger: Logger)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val text = url.toString()
        val html = fetchPage(url)
        val thirdParty = parsePlanetMinecraft(html)
        logger.debug { "PlanetMinecraft: third-party=$thirdParty" }
        if (thirdParty != null) return follow(configs, thirdParty, sink)
        val jump = parsePlanetMinecraftJump(html)
        raise(
            jump?.let { SiteError.Prohibited(url, "mirror jump requires a browser: $it") }
                ?: SiteError.Unavailable(url, "public download")
        )
    }
}

internal fun parsePlanetMinecraft(html: String): Url? =
    Ksoup.parse(html)
        .selectFirst("[title^='Download from third-party:']")
        ?.attr("title")
        ?.substringAfter("third-party:", "")
        ?.trim()
        ?.takeIf { it.startsWith("http") }
        ?.let {
            try {
                Url(it)
            } catch (_: Exception) {
                null
            }
        }

internal fun parsePlanetMinecraftJump(html: String): Url? =
    Ksoup.parse(html).select("a[href]")
        .map { it.attr("href") }
        .firstOrNull { PMC_JUMP.find(it) != null }
        ?.let {
            try {
                Url("https://www.planetminecraft.com$it")
            } catch (_: Exception) {
                null
            }
        }

private val PMC_JUMP = Regex2("""/project/[^/]+/[^/]+/download/\d+""", RegexOption.IGNORE_CASE)
