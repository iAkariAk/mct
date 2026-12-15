package mct.extra.download.map

import arrow.core.raise.Raise
import arrow.core.raise.context.either
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import mct.LoggerHolder
import mct.logger
import okio.Sink


@SerialName(CtmMaps.WEBSITE)
class CtmMaps(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        const val WEBSITE = "ctmmaps"
        val DOMAINS = listOf(
            "ctmmaps.com",
            "www.ctmmaps.com"
        )
        const val API_KEY =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InF0eGpidWtqeXV5bHFqZ2lwaHhzIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NzU2NTYzNzMsImV4cCI6MjA5MTIzMjM3M30.JBgF0FaS4JkzsKvxAQdC2tQSVhoStIosH5l6vmnkirY"
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website get() = WEBSITE
        override val domains = DOMAINS

        // https://www.ctmmaps.com/map/xxx
        override fun validateDownloadable(url: Url) = url.segments.size == 2 && url.segments.first() == "map"
        override fun withConfig(config: NoConfig) = CtmMaps(config)
        override fun withoutConfig() = CtmMaps()
    }


    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>)
    internal suspend fun getInnerUrl(url: Url, configs: MapDownloaderConfigSet = emptyMap()): Url {
        val id = url.segments[1]
        val response = guarded(url) {
            globalHttpClient.get("https://qtxjbukjyuylqjgiphxs.supabase.co/rest/v1/maps") {
                parameter("select", "*")
                parameter("slug", "eq.$id")

                header("Apikey", API_KEY)
                header(HttpHeaders.Authorization, "Bearer $API_KEY")
                header(HttpHeaders.Accept, "application/vnd.pgrst.object+json")
            }
        }
        ensureSuccess(url, response)
        val body = guarded(url) { response.body<JsonObject>() }
        val links = parseDownloadLinks(body)
        ensure(links.isNotEmpty()) { SiteError.Missing(url, "download link") }
        for (candidate in links) {
            if (either { MapDownloader.create(candidate, configs) }.getOrNull() != null) return candidate
        }
        raise(SiteError.Unsupported(url, "no supported download link"))
    }

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val innerUrl = getInnerUrl(url, configs)
        logger.info { "CTMMaps: $innerUrl" }
        val downloader = MapDownloader.create(innerUrl, configs)
            ?: raise(SiteError.Unsupported(url, "no matching downloader"))
        return downloader.download(configs, innerUrl, sink)
    }

    override fun close() {}
}

internal fun parseDownloadLinks(body: JsonObject): List<Url> = buildList {
    fun addUrl(raw: String?) {
        val value = raw?.takeIf { it.isNotBlank() } ?: return
        try {
            add(Url(value))
        } catch (_: Exception) {
        }
    }
    addUrl((body["download"] as? JsonPrimitive)?.contentOrNull)
    (body["download_links"] as? JsonObject)?.values?.forEach { element ->
        addUrl((element as? JsonPrimitive)?.contentOrNull)
    }
}
