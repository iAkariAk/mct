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

class MinecraftMcWorld(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("minecraft-mcworld.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "minecraft-mcworld"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = MCWORLD_POST_PATH matches url.encodedPath
        override fun withConfig(config: NoConfig) = MinecraftMcWorld(config)
        override fun withoutConfig() = MinecraftMcWorld()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val html = fetchPage(url)
        val [postId, type] = parseMcWorldDownload(html)
            ?: raise(SiteError.Missing(url, "download button"))
        val endpoint = Url("https://minecraft-mcworld.com/dl/?postid=$postId&type=$type")
        val [target, status] = redirectTarget(endpoint)
        ensure(status.isSuccess()) { SiteError.Http(endpoint, status.value) }
        ensure("/dl-error/" !in target.encodedPath) { SiteError.Unavailable(url, "download button") }
        logger.info { "MinecraftMcWorld: $target" }
        if (target.host.endsWith("minecraft-mcworld.com") || isArchiveName(target.encodedPath)) {
            stream(target, sink, referer = url)
        } else {
            follow(configs, target, sink)
        }
    }
}

internal fun parseMcWorldDownload(html: String): Pair<String, String>? {
    val buttons = Ksoup.parse(html)
        .select("div.download-bt[onclick]")
        .mapNotNull { element ->
            val match = MCWORLD_BUTTON.find(element.attr("onclick")) ?: return@mapNotNull null
            McWorldButton(
                postId = match.groupValues[1],
                type = match.groupValues[2],
                classes = element.attr("class"),
                label = element.text().lowercase()
            )
        }
    val main = buttons.filterNot { "file-else" in it.classes || "追加ファイル" in it.label }
    val selected = main.firstOrNull { "(zip)" in it.label }
        ?: main.firstOrNull { "(mcworld)" in it.label }
        ?: main.firstOrNull()
        ?: buttons.firstOrNull()
    return selected?.let { it.postId to it.type }
}

private data class McWorldButton(
    val postId: String,
    val type: String,
    val classes: String,
    val label: String
)

private val MCWORLD_POST_PATH = Regex2("""/?\d+/?$""")

private val MCWORLD_BUTTON = Regex2(
    """download_bt_func\(\s*(\d+)\s*,\s*(\d+)\s*\)""",
    RegexOption.IGNORE_CASE
)
