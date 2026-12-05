package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.cookies.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mct.Logger
import mct.MCTError
import mct.util.unreachable
import okio.Sink

sealed interface MapDownloaderError : MCTError


// website : config
typealias MapDownloaderConfigSet = Map<String, MapDownloaderConfig>

@Serializable
sealed interface MapDownloaderConfig

sealed class MapDownloader<C : MapDownloaderConfig>(
    val config: C
) : AutoCloseable {
    companion {
        internal val globalHttpClient = HttpClient(::configClient)

        internal fun configClient(config: HttpClientConfig<*>) = config.apply {
            install(ContentNegotiation) {
                json()
            }

            install(HttpCookies)

            install(HttpTimeout) {
                connectTimeoutMillis = 30_000
                requestTimeoutMillis = 30_000
                socketTimeoutMillis = 30_000
            }
        }

        internal const val UA =
            """Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36"""
    }

    abstract val domains: List<String>

    override fun close() {}

    context(_: Raise<MapDownloaderError>, logger: Logger)
    abstract suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink)
}


interface MapDownloaderFactory<C : MapDownloaderConfig> {
    val website: String
    val domains: List<String>

    fun validateDownloadable(url: Url): Boolean

    fun withConfig(config: C): MapDownloader<C>
}

interface OptionalMapDownloaderFactory<C : MapDownloaderConfig> : MapDownloaderFactory<C> {
    fun withoutConfig(): MapDownloader<C>
}


@Suppress("ClassName")
@Serializable
@SerialName("_dead")
private data object _DEAD_CONFIG : MapDownloaderConfig

// Sentinel
@Suppress("ClassName")
private object DEAD_WEBSITE : MapDownloaderFactory<_DEAD_CONFIG> {
    override val website = "_dead"
    override fun validateDownloadable(url: Url) = false
    override fun withConfig(config: _DEAD_CONFIG): MapDownloader<_DEAD_CONFIG> = unreachable

    val DOMAINS = emptyList<String>()

    override val domains = DOMAINS
}


private val factories = buildMap {
    fun List<String>.associate(factory: MapDownloaderFactory<*>) {
        associateWithTo(this@buildMap) { factory }
    }

    listOf(
        CtmMaps.Factory,
        MediaFire.Factory,
        GoogleDrive.Factory,
        Dropbox.Factory,
        Mega.Factory,
        CtmRepository.Factory,
        DirectFile.Factory,
        ShortLink.Factory,
        MinecraftMaps.Factory,
        Crowdford.Factory,
        PlanetMinecraft.Factory,
        CurseForge.Factory,
        GetUploader.Factory,
        GitHub.Factory,
        Lanzou.Factory,
        ItchIo.Factory,
        ForumPage.Factory,
        YouTube.Factory,
        ClosedSite.Factory
    ).forEach { it.domains.associate(it) }
    DEAD_WEBSITE.domains.associate(DEAD_WEBSITE)
}


sealed interface CreateMapDownloaderError : MapDownloaderError {
    data class DeadWebsite(val domain: String) : CreateMapDownloaderError {
        override val message = "The website $domain was dead."
    }

    data class InvalidatedUrl(val domain: String, val url: Url) : CreateMapDownloaderError {
        override val message = "$url isn't a downloadable for $domain"
    }

    data class MissingConfig(val domain: String) : CreateMapDownloaderError {
        override val message = "Missing `$domain` in download WEBSITE."
    }
}

context(_: Raise<CreateMapDownloaderError>)
companion fun MapDownloader.create(url: Url, configs: MapDownloaderConfigSet = emptyMap()): MapDownloader<*>? {
    val domain = url.host
    val factory = factories[domain]
        ?: factories.entries.firstOrNull { domain.endsWith(".${it.key}") }?.value
        ?: return null
    ensure(factory !is DEAD_WEBSITE) {
        CreateMapDownloaderError.DeadWebsite(domain)
    }
    ensure(factory.validateDownloadable(url)) {
        CreateMapDownloaderError.InvalidatedUrl(domain, url)
    }
    val config = configs[factory.website] ?: factory.domains.firstNotNullOfOrNull(configs::get)

    @Suppress("UNCHECKED_CAST")
    return when {
        config == null && factory !is OptionalMapDownloaderFactory -> raise(
            CreateMapDownloaderError.MissingConfig(
                domain
            )
        )

        config == null && factory is OptionalMapDownloaderFactory -> factory.withoutConfig()
        config != null -> (factory as MapDownloaderFactory<MapDownloaderConfig>).withConfig(config)
        else -> unreachable
    }
}