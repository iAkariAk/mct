package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.extra.FAKE_UA
import mct.logger
import mct.util.Regex2
import okio.Sink

class MinecraftMaps(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("minecraftmaps.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "minecraftmaps"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = MinecraftMaps(config)
        override fun withoutConfig() = MinecraftMaps()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val html = fetchPage(url)
        val mapId = parseMinecraftMapsId(html)
            ?: raise(SiteError.Missing(url, "map id"))
        val api = Url("https://www.minecraftmaps.com/api/download/$mapId")
        val response = guarded(api) {
            globalHttpClient.get(api) {
                headers { appendAll(MAPS_HEADERS) }
            }
        }
        ensure(response.status.value != 403) {
            SiteError.Prohibited(
                url,
                "minecraftmaps api blocked by Cloudflare (error 1020)."
            )
        }
        ensureSuccess(api, response)
        val info = parseJson(api, guarded(api) { response.bodyAsText() }) as? JsonObject
            ?: raise(SiteError.InvalidResponse(api, "unexpected json"))
        val type = info["downloadType"]?.jsonPrimitive?.contentOrNull
        logger.info { "MinecraftMaps: id=$mapId kind=$type" }
        val target = (if (type == "EXTERNAL") info["externalUrl"] else info["downloadUrl"])
            ?: info["externalUrl"]
        val direct = target?.jsonPrimitive?.contentOrNull
            ?: raise(SiteError.Missing(api, "download url"))
        if (type == "EXTERNAL") follow(configs, urlOf(direct), sink) else stream(urlOf(direct), sink)
    }
}

internal fun parseMinecraftMapsId(html: String): String? =
    firstGroup(html, MCMAPS_MAP_ID)

private val MAPS_HEADERS = Headers.build {
    append(HttpHeaders.UserAgent, FAKE_UA)
    append(HttpHeaders.Accept, "application/json, text/plain, */*")
    append(HttpHeaders.Referrer, "https://www.minecraftmaps.com/")
    append("X-Requested-With", "XMLHttpRequest")
}

private val MCMAPS_MAP_ID = Regex2("""\\?"map\\?":\{[^{}]*?\\?"id\\?":(\d+)""", RegexOption.IGNORE_CASE)
