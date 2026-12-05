package mct.extra.download.map

import arrow.core.raise.Raise
import arrow.core.raise.context.raise
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Sink

sealed interface CTMMapsError : MapDownloaderError {
    data class UnsupportedUrl(val url: Url) : CTMMapsError {
        override val message = "Unsupported url: $url"
    }
}

@Serializable
@SerialName(CTMMaps.WEBSITE)
data class CTMMapsConfig(
    val configs: MapDownloaderConfigSet = mapOf()
) : MapDownloaderConfig {
    companion {
        val Empty = CTMMapsConfig()
    }
}

@SerialName(CTMMaps.WEBSITE)
class CTMMaps(config: CTMMapsConfig = CTMMapsConfig.Empty) : MapDownloader<CTMMapsConfig>(config) {
    companion {
        const val WEBSITE = "ctmmaps"
        val DOMAINS = listOf(
            "ctmmaps.com",
            "www.ctmmaps.com"
        )
        const val API_KEY =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InF0eGpidWtqeXV5bHFqZ2lwaHhzIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NzU2NTYzNzMsImV4cCI6MjA5MTIzMjM3M30.JBgF0FaS4JkzsKvxAQdC2tQSVhoStIosH5l6vmnkirY"
    }

    object Factory : OptionalMapDownloaderFactory<CTMMapsConfig> {
        override val website get() = WEBSITE
        override val domains = DOMAINS

        // https://www.ctmmaps.com/map/xxx
        override fun validateDownloadable(url: Url) = url.segments.size == 2 && url.segments.first() == "map"
        override fun withConfig(config: CTMMapsConfig) = CTMMaps(config)
        override fun withoutConfig() = CTMMaps()
    }


    override val domains = DOMAINS

    internal suspend fun getInnerUrl(url: Url): Url {
        val id = url.segments[1]
        val body = globalHttpClient.get("https://qtxjbukjyuylqjgiphxs.supabase.co/rest/v1/maps") {
            parameter("select", "*")
            parameter("slug", "eq.$id")

            header("Apikey", API_KEY)
            header(HttpHeaders.Authorization, "Bearer $API_KEY")
            header(HttpHeaders.Accept, "application/vnd.pgrst.object+json")
        }.body<JsonObject>()
        return Url(body["download"]!!.jsonPrimitive.content)
    }

    context(_: Raise<MapDownloaderError>)
    override suspend fun download(url: Url, sink: Sink) {
        val innerUrl = getInnerUrl(url)
        val downloader = MapDownloader.create(innerUrl, config.configs)
            ?: raise(CTMMapsError.UnsupportedUrl(innerUrl))
        return downloader.download(innerUrl, sink)
    }

    override fun close() {}

    override fun toString() = "MapDownload<CTMMaps> + $config"

}