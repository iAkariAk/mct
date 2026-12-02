package mct.gui.platform

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okio.*
import okio.Path.Companion.toPath

/** Seams shared by both JVM targets; `desktopMain`/`androidMain` add only the differing declarations. */

actual val platformFileSystem: FileSystem get() = FileSystem.SYSTEM
actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO

/** Bounded retry so a flaky CDN response does not fail the whole language-file download. */
actual fun createDownloadClient(): HttpClient = HttpClient(CIO) {
    install(ContentNegotiation) { json() }
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
        connectTimeoutMillis = 60_000
        socketTimeoutMillis = 60_000
    }
    install(HttpRequestRetry) {
        maxRetries = 3
        exponentialDelay()
    }
}

/** `okio.openZip` is in okio's `zlibMain`, not common metadata, so this cannot live in commonMain. */
actual fun copyZipEntry(zipPath: Path, entryName: String, target: Path) {
    platformFileSystem.openZip(zipPath).use { zip ->
        zip.source(entryName.toPath()).buffer().use { source ->
            platformFileSystem.sink(target).use(source::readAll)
        }
    }
}
