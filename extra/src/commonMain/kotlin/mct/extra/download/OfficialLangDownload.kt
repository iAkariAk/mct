package mct.extra.download

import arrow.core.raise.context.Raise
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.*
import mct.util.IO
import mct.util.io.readZip
import mct.util.removePrefixOrNull
import no.synth.kmpzip.okio.asSource
import okio.Path
import okio.buffer
import okio.use

sealed interface OfficialLangDownloadError : MCTError {
    data class VersionNotFound(val version: String) : OfficialLangDownloadError {
        override val message = "Version $version unfounded"
    }
}

context(_: LoggerHolder, _: FSHolder, _: Raise<OfficialLangDownloadError>)
suspend fun downloadOfficialLang(
    mcVersion: String = "latest", output: Path, concurrency: Int = 20
) = HttpClient() {
    install(ContentNegotiation) {
        json()
    }


    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
        connectTimeoutMillis = 60_000
        socketTimeoutMillis = 60_000
    }

    install(HttpRequestRetry) {
        maxRetries = 5

        exponentialDelay()
    }
}.use { client ->
    coroutineScope {
        val dispatcher = Dispatchers.IO.limitedParallelism(concurrency)

        val totalVersionManifest =
            client.get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json").body<JsonObject>()
        val id = if (mcVersion == "latest") {
            val latest = totalVersionManifest["latest"]!!.jsonObject
            (latest["snapshot"] ?: latest["release"]!!).jsonPrimitive.content
        } else mcVersion
        val versions = totalVersionManifest["versions"]!!.jsonArray
        val version = versions.find { it.jsonObject["id"]!!.jsonPrimitive.content == id }?.jsonObject ?: raise(
            OfficialLangDownloadError.VersionNotFound(mcVersion)
        )
        logger.info { "Got version: $id" }
        val versionDir = output / id
        val cacheDir = versionDir / "caches"
        fs.createDirectories(cacheDir)

        val versionUrl = version["url"]!!.jsonPrimitive.content
        logger.debug { "Get version manifest from $versionUrl" }
        val versionManifest = client.get(versionUrl).body<JsonObject>()
        val clientJar = versionManifest["downloads"]!!.jsonObject["client"]!!.jsonObject
        val clientJarSha1 = clientJar["sha1"]!!.jsonPrimitive.content
        val clientJarUrl = clientJar["url"]!!.jsonPrimitive.content
        val clientJarFile = cacheDir / "client.jar"

        fun langFile(code: String) = versionDir / "$code.json"

        launch(dispatcher) {
            client.downloadAndValidate(clientJarUrl, clientJarFile, clientJarSha1)
            logger.info { "Downloaded client.jar with sha1: $clientJarSha1" }

            fs.readZip(clientJarFile) { zis ->
                val _ = generateSequence { zis.nextEntry }
                    .firstOrNull { it.name == "assets/minecraft/lang/en_us.json" }
                    ?: error("Cannot find `assets/minecraft/lang/en_us.json` in client.jar")

                zis.asSource().buffer().use { source ->
                    fs.sink(langFile("en_us")).use { sink ->
                        source.readAll(sink)
                    }
                }
            }
            logger.info { "Got en_us.json from client.jar" }
        }

        val assetIndexUrl = versionManifest["assetIndex"]!!.jsonObject["url"]!!.jsonPrimitive.content
        val assetIndex = client.get(assetIndexUrl).body<JsonObject>()
        val assets = assetIndex["objects"]!!.jsonObject
        assets.asSequence().mapNotNull { [fileName, asset] ->
            fileName.removePrefixOrNull("minecraft/lang/")?.let { langFileName ->
                langFileName.toString() to asset.jsonObject
            }
        }.forEach { [fileName, asset] ->
            val assetSha1 = asset.jsonObject["hash"]!!.jsonPrimitive.content
            val assetUrl = "https://resources.download.minecraft.net/${assetSha1.take(2)}/$assetSha1"
            launch(dispatcher) {
                client.downloadAndValidate(assetUrl, versionDir / fileName, assetSha1)
                logger.info { "Downloaded $fileName." }
            }
        }
    }

    logger.info { "Done" }
}


