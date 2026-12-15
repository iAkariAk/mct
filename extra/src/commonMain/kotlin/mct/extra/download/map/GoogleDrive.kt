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

class GoogleDrive(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("drive.google.com", "docs.google.com", "drive.usercontent.google.com")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "drive"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) =
            driveFileId(url) != null || "/folders/" in url.toString()

        override fun withConfig(config: NoConfig) = GoogleDrive(config)
        override fun withoutConfig() = GoogleDrive()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        val folder = firstGroup(urlString, DRIVE_FOLDER_ID)
        if (folder != null) {
            val candidates = resolveFolder(folder, 0)
            ensure(candidates.isNotEmpty()) { SiteError.Missing(url, "download file") }
            logger.debug { "GoogleDrive: ${candidates.size} folder candidates" }
            return firstDownloadSuccess(sink, candidates.map { StreamDownloadAttempt(it) })
        }
        val id = driveFileId(url) ?: raise(SiteError.Missing(url, "file id"))
        logger.info { "GoogleDrive: file $id" }
        stream(driveFileUrl(id), sink)
    }

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    private suspend fun resolveFolder(id: String, depth: Int): List<Url> {
        val page = either {
            fetchPage(Url("https://drive.google.com/embeddedfolderview?id=$id#list"))
        }
        val failure = page.fold({ it.message }, { null })
        val html = page.getOrNull() ?: run {
            logger.warning { "GoogleDrive: folder $id failed ($failure); skipping" }
            return emptyList()
        }
        val [files, dirs] = parseDriveFolder(html)
        val archives = files.filter { [_, name] -> isArchiveName(name) }
        val preferred = archives.filter { [_, name] -> isMapName(name) }
            .ifEmpty { archives.filterNot { [_, name] -> isResourceName(name) } }
            .ifEmpty { archives }
        if (preferred.isNotEmpty()) return preferred.take(3).map { driveFileUrl(it.first) }
        if (depth >= 3) return emptyList()
        return dirs.take(2).flatMap { resolveFolder(it, depth + 1) }.take(6)
    }
}

internal fun driveFileUrl(id: String): Url =
    Url("https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t")

internal fun driveFileId(url: Url): String? = driveFileId(url.toString())

private fun driveFileId(raw: String): String? =
    firstGroup(raw, DRIVE_FILE_ID)
        ?: firstGroup(raw, DRIVE_ID_PARAM)

internal fun parseDriveFolder(html: String): Pair<List<Pair<String, String>>, List<String>> {
    val document = Ksoup.parse(html)
    val files = mutableListOf<Pair<String, String>>()
    val dirs = mutableListOf<String>()
    for (entry in document.select("div.flip-entry")) {
        val name = entry.selectFirst(".flip-entry-title")?.text()?.trim().orEmpty()
        val href = (entry.selectFirst("a[href]") ?: entry.selectFirst("[href]"))
            ?.attr("href")
            .orEmpty()
        val file = driveFileId(href)
        if (file != null) {
            files += file to name
            continue
        }
        firstGroup(href, DRIVE_FOLDER_ID)?.let(dirs::add)
    }
    return files to dirs
}

private val DRIVE_FOLDER_ID = Regex2("""/folders/([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE)
private val DRIVE_FILE_ID = Regex2("""/file/d/([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE)
private val DRIVE_ID_PARAM = Regex2("""[?&]id=([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE)
