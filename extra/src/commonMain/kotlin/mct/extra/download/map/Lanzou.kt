package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.http.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink

class Lanzou(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("lanzoue.com", "lanzous.com", "lanzoux.com", "lanzoui.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "lanzou"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = Lanzou(config)
        override fun withoutConfig() = Lanzou()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val html = fetchPage(url)
        val [endpoint, sign] = parseLanzou(html, url) ?: raise(SiteError.Missing(url, "ajax endpoint"))
        val response = postForm(
            endpoint,
            mapOf("action" to "downprocess", "sign" to sign, "kd" to "1", "ves" to "1"),
            referer = url
        )
        val data = parseJson(url, response) as? JsonObject
            ?: raise(SiteError.InvalidResponse(url, "unexpected json"))
        val direct = lanzouDirect(data) ?: run {
            val info = data["inf"]?.jsonPrimitive?.contentOrNull
            if (!info.isNullOrBlank()) raise(SiteError.Prohibited(url, info))
            raise(SiteError.InvalidResponse(url, "file url missing"))
        }
        logger.info { "Lanzou: $direct" }
        stream(urlOf(direct), sink, referer = url)
    }
}

internal fun lanzouDirect(data: JsonObject): String? {
    val dom = data["dom"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val tail = data["url"]?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.isNotEmpty() && it != "0" } ?: return null
    return "$dom/file/$tail"
}

internal fun parseLanzou(html: String, baseUrl: Url): Pair<Url, String>? {
    val endpoint = firstGroup(html, LANZOU_ENDPOINT) ?: return null
    val sign = allGroups(html, LANZOU_SIGN).lastOrNull { it.isNotEmpty() } ?: return null
    val url = runCatching { absoluteUrl(baseUrl, endpoint) }.getOrNull() ?: return null
    return url to sign
}

private val LANZOU_ENDPOINT = Regex2("""url\s*:\s*'([^']*ajax\w*\.php\?file=\d+)'""", RegexOption.IGNORE_CASE)
private val LANZOU_SIGN = Regex2("""var\s+isngis\s*=\s*'([^']+)'""", RegexOption.IGNORE_CASE)
