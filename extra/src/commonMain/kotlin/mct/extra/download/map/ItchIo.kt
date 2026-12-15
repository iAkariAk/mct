package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import mct.LoggerHolder
import mct.logger
import okio.Sink

class ItchIo(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("itch.io")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "itch"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) = true
        override fun withConfig(config: NoConfig) = ItchIo(config)
        override fun withoutConfig() = ItchIo()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val html = fetchPage(url)
        val [csrf, upload] = parseItchIo(html) ?: raise(SiteError.Missing(url, "csrf/upload id"))
        val response = postForm(
            Url("https://${url.host}/download_url"),
            mapOf("csrf_token" to csrf, "upload_id" to upload),
            referer = url
        )
        val direct = (parseJson(url, response) as? JsonObject)
            ?.get("url")?.jsonPrimitive?.contentOrNull
            ?: raise(SiteError.InvalidResponse(url, "download url missing"))
        logger.info { "Itch: $direct" }
        stream(urlOf(direct), sink, referer = url)
    }
}

internal fun parseItchIo(html: String): Pair<String, String>? {
    val document = Ksoup.parse(html)
    val csrf = document.selectFirst("[name=csrf_token]")?.attr("value") ?: return null
    val upload = document.selectFirst("[data-upload_id]")?.attr("data-upload_id") ?: return null
    return csrf to upload
}
