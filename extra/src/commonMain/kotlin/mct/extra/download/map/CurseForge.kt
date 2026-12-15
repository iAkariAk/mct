package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink

class CurseForge(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("curseforge.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "curseforge"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) =
            "/worlds/" in url.encodedPath && "/members/" !in url.encodedPath

        override fun withConfig(config: NoConfig) = CurseForge(config)
        override fun withoutConfig() = CurseForge()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        ensure("/members/" !in urlString) { SiteError.Unsupported(url, "author page, not a map page") }
        val match = CURSEFORGE_WORLD.find(urlString)
            ?: raise(SiteError.Missing(url, "world"))
        val section = match.groupValues[1]
        val slug = match.groupValues[2]
        val filesUrl = Url("https://www.curseforge.com/$section/worlds/$slug/files")
        val html = fetchPage(filesUrl)
        val [fileId, fileName] = parseCurseForge(html)
            ?: raise(SiteError.Missing(filesUrl, "file id"))
        ensure(fileName.isNotEmpty()) { SiteError.Missing(filesUrl, "file name") }
        logger.info { "CurseForge: file $fileId ($fileName)" }
        val cdn = Url(
            "https://mediafilez.forgecdn.net/files/${fileId.take(4)}/${fileId.drop(4)}/" +
                    fileName.encodeURLPathPart()
        )
        stream(cdn, sink)
    }
}

internal fun parseCurseForge(html: String): Pair<String, String>? {
    val anchors = Ksoup.parse(html).select("a[href]")
    for (anchor in anchors) {
        val id = firstGroup(anchor.attr("href"), CURSEFORGE_FILE_ID) ?: continue
        val name = anchor.text().trim()
        if (name.endsWith(".zip", true) || name.endsWith(".mcworld", true)) return id to name
    }
    val id = anchors.firstNotNullOfOrNull { firstGroup(it.attr("href"), CURSEFORGE_FILE_ID) }
    return id?.let { it to "" }
}

private val CURSEFORGE_WORLD = Regex2("""/([^/?#]+)/worlds/([^/?#]+)""", RegexOption.IGNORE_CASE)
private val CURSEFORGE_FILE_ID = Regex2("""/files/(\d{5,})""", RegexOption.IGNORE_CASE)
