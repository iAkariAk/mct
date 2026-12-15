package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.either
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink

class ForumPage(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf(
            "minecraftforum.net",
            "minecraftforum.de",
            "minecraftmin.net",
            "forum.gamer.com.tw",
            "sites.google.com",
            "minecraft-france.fr",
            "minecraft-mods.ru",
            "vechsdavion.com",
            "coldfusionmaps.com",
            "superhostile.mindcracklp.com"
        )
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "forum"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = ForumPage(config)
        override fun withoutConfig() = ForumPage()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        if ("linkout" in urlString && "remoteUrl=" in urlString) {
            val remote = url.parameters["remoteUrl"] ?: raise(SiteError.Missing(url, "remoteUrl"))
            val destination = try {
                Url(percentDecode(remote))
            } catch (_: Exception) {
                raise(SiteError.InvalidUrl(remote, "malformed remoteUrl"))
            }
            return follow(configs, destination, sink)
        }
        val live = either { fetchPage(url) }
        val failure = live.fold({ it.message }, { null })
        val html = live.getOrNull() ?: run {
            logger.warning { "Forum: live page failed ($failure); trying Wayback Machine" }
            fetchPage(Url("https://web.archive.org/web/2/$urlString"))
        }
        val candidates = extractForumCandidates(html, url)
        logger.debug { "Forum: ${candidates.size} candidate links" }
        ensure(candidates.isNotEmpty()) { SiteError.Missing(url, "download link") }
        val attempts: List<DownloadAttempt> = candidates.take(4).mapNotNull { [_, candidate] ->
            val path = candidate.encodedPath
            if (path.endsWith(".zip", true) || path.endsWith(".mcworld", true)) {
                return@mapNotNull StreamDownloadAttempt(candidate)
            }
            val next = either { MapDownloader.create(candidate, configs) }.getOrNull()
                ?: return@mapNotNull null
            return@mapNotNull UrlDownloadAttempt(next, configs, candidate)
        }
        ensure(attempts.isNotEmpty()) { SiteError.Missing(url, "supported download link") }
        firstDownloadSuccess(sink, attempts)
    }
}

internal fun extractForumCandidates(html: String, baseUrl: Url): List<Pair<String, Url>> {
    val document = Ksoup.parse(html)
    val sources = buildList {
        document.select("[href]").forEach { add(it.attr("href")) }
        document.select("[src]").forEach { add(it.attr("src")) }
        addAll(document.text().split(' ', '\n', '\t', '\r'))
    }
    val result = mutableListOf<Pair<String, Url>>()
    val seen = mutableSetOf<Url>()
    for ([kind, pattern] in FORUM_PATTERNS) {
        for (source in sources) {
            var value = pattern.find(source)?.value ?: continue
            value = value.replace("&amp;", "&").replace("\\/", "/")
                .trimEnd('"', ',', '\'', ')', '>')
            val target = when {
                value.startsWith("//") -> try {
                    Url("https:$value")
                } catch (_: Exception) {
                    continue
                }

                value.startsWith("/") -> runCatching { absoluteUrl(baseUrl, value) }.getOrNull()
                    ?: continue

                else -> try {
                    Url(value)
                } catch (_: Exception) {
                    continue
                }
            }
            if (!seen.add(target)) continue
            if (kind == "zip" && listOf("mediafire.com", "drive.google", "dropbox.com", "mega.nz")
                    .any { it in target.toString() }
            ) continue
            result += kind to target
        }
    }
    return result
}

private val FORUM_PATTERNS = listOf(
    "mediafire" to Regex2(
        """(https?://(?:www\.)?mediafire\.com/(?:file|download)/[^"'\s<>]+)""",
        RegexOption.IGNORE_CASE
    ),
    "drive" to Regex2(
        """(https?://drive\.google\.com/(?:file/d/[A-Za-z0-9_-]+|open\?id=[A-Za-z0-9_-]+)[^"'\s<>]*)""",
        RegexOption.IGNORE_CASE
    ),
    "dropbox" to Regex2("""(https?://(?:www\.)?dropbox\.com/(?:scl/fi|s)/[^"'\s<>]+)""", RegexOption.IGNORE_CASE),
    "mega" to Regex2("""(https?://mega\.nz/(?:file|folder)/[^"'\s<>]+)""", RegexOption.IGNORE_CASE),
    "linkout" to Regex2(
        """(https?://(?:www\.)?minecraftforum\.net/linkout\?remoteUrl=[^"'\s<>]+)""",
        RegexOption.IGNORE_CASE
    ),
    "zip" to Regex2(
        """((?:https?://[^"'\s<>]+|/[^"'\s<>]\S*)\.(?:zip|mcworld)(?:\?[^"'\s<>]*)?)""",
        RegexOption.IGNORE_CASE
    )
)
