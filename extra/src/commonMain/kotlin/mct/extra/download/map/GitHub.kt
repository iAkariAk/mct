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

class GitHub(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("github.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "github"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = GitHub(config)
        override fun withoutConfig() = GitHub()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        if ("/releases/download/" in urlString) {
            return stream(url, sink)
        }
        val base = firstGroup(urlString, GITHUB_BASE)?.let(::Url)
            ?: raise(SiteError.Missing(url, "repository"))
        val html = fetchPage(Url("$base/releases/latest"))
        val repo = base.encodedPath.removePrefix("/")
        var assets = parseGitHubAssets(html, repo)
        if (assets.isEmpty()) {
            val fragment = githubReleaseFragment(html)
            if (fragment != null) assets = parseGitHubAssets(fetchPage(fragment), repo)
        }
        val ordered = orderGitHubAssets(assets)
        ensure(ordered.isNotEmpty()) { SiteError.Missing(url, "release asset") }
        logger.debug { "GitHub: assets $ordered" }
        firstDownloadSuccess(sink, ordered.take(4).map { StreamDownloadAttempt(it) })
    }
}

internal fun githubReleaseFragment(html: String): Url? =
    Ksoup.parse(html).select("include-fragment[src]")
        .map { it.attr("src") }
        .firstOrNull { "/releases/expanded_assets/" in it }
        ?.let { runCatching { absoluteUrl(Url("https://github.com"), it) }.getOrNull() }

internal fun parseGitHubAssets(html: String, repo: String): List<Url> {
    val prefix = "/$repo/releases/download/"
    val hrefs = Ksoup.parse(html).select("a[href]").map { it.attr("href") }
    val exact = hrefs.filter { it.startsWith(prefix) }
    val fallback = hrefs.filter { it.startsWith("/") && "/releases/download/" in it }
    return (exact.ifEmpty { fallback }).mapNotNull { href ->
        try {
            Url("https://github.com$href")
        } catch (_: Exception) {
            null
        }
    }.distinct()
}

internal fun orderGitHubAssets(assets: List<Url>): List<Url> {
    fun name(url: Url) = url.encodedPath.substringAfterLast('/')
    val archives = assets.filter { isArchiveName(name(it)) }
    val maps = archives.filter { isMapName(name(it)) }
    val plain = archives.filterNot { isResourceName(name(it)) }
    return buildList {
        addAll(maps)
        addAll(plain)
        addAll(archives)
        addAll(assets)
    }.distinct()
}

internal fun pickGitHubAsset(assets: List<Url>): Url? = orderGitHubAssets(assets).firstOrNull()

private val GITHUB_BASE = Regex2("""(https://github\.com/[^/]+/[^/?#]+)""", RegexOption.IGNORE_CASE)
