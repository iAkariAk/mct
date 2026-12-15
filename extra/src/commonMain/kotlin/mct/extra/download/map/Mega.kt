package mct.extra.download.map

import arrow.core.raise.context.Raise
import arrow.core.raise.context.either
import arrow.core.raise.context.ensure
import arrow.core.raise.context.raise
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.io.okio.asKotlinxIoRawSink
import kotlinx.serialization.json.*
import mct.LoggerHolder
import mct.logger
import mct.util.Regex2
import okio.Sink
import kotlin.io.encoding.Base64
import kotlin.random.Random

class Mega(config: NoConfig = NoConfig) : MapDownloader<NoConfig>(config) {
    companion {
        val DOMAINS = listOf("mega.nz", "mega.co.nz")
        val API = Url("https://g.api.mega.co.nz/cs")
    }

    object Factory : OptionalMapDownloaderFactory<NoConfig> {
        override val website = "mega"
        override val domains = DOMAINS
        override fun validateDownloadable(url: Url) =
            "/file/" in url.encodedPath || "/folder/" in url.encodedPath ||
                    "#!" in url.toString() || "#F!" in url.toString()

        override fun withConfig(config: NoConfig) = Mega(config)
        override fun withoutConfig() = Mega()
    }

    override val domains = DOMAINS

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    override suspend fun download(configs: MapDownloaderConfigSet, url: Url, sink: Sink) {
        val urlString = url.toString()
        val fragment = urlString.substringAfter('#', "")
        if ("/folder/" in urlString || "#F!" in urlString) {
            downloadFolder(url, fragment, sink)
        } else {
            downloadFile(url, fragment, sink)
        }
    }

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    private suspend fun downloadFile(url: Url, fragment: String, sink: Sink) {
        val urlString = url.toString()
        val id = firstGroup(urlString, MEGA_FILE_ID)
            ?: firstGroup(urlString, MEGA_LEGACY_FILE_ID)
            ?: raise(SiteError.Missing(url, "file id"))
        val encodedKey = megaKey(url, fragment)
        ensure(encodedKey.isNotEmpty()) { SiteError.InvalidUrl(urlString, "missing key") }
        val key8 = megaA32(megaDecode(url, encodedKey))
        if (key8.size < 8) raise(SiteError.InvalidUrl(urlString, "key is ${key8.size * 4} bytes"))
        val response = api("n=$id", """[{"a":"g","g":1,"p":"$id"}]""")
        val node = response.firstOrNull() as? JsonObject
            ?: raise(SiteError.Unavailable(url, "file"))
        val direct = node["g"]?.jsonPrimitive?.contentOrNull
            ?: raise(SiteError.InvalidResponse(url, "download url missing"))
        logger.info { "Mega: file $id" }
        streamMega(urlOf(direct), key8, sink)
    }

    context(_: Raise<MapDownloaderError>, _: LoggerHolder)
    private suspend fun downloadFolder(url: Url, fragment: String, sink: Sink) {
        val urlString = url.toString()
        val id = firstGroup(urlString, MEGA_FOLDER_ID)
            ?: firstGroup(urlString, MEGA_LEGACY_FOLDER_ID)
            ?: raise(SiteError.Missing(url, "folder id"))
        val encodedKey = megaFolderKey(url, fragment)
        val folderKey = megaA32(megaDecode(url, encodedKey))
        if (folderKey.size != 4) {
            raise(SiteError.InvalidUrl(urlString, "folder key is ${folderKey.size * 4} bytes"))
        }
        logger.debug { "Mega: folder $id" }
        val response = api("n=$id", """[{"a":"f","c":1,"r":1,"ca":1}]""")
        val root = response.firstOrNull() as? JsonObject
            ?: raise(SiteError.Unavailable(url, "folder"))
        val nodes = (root["f"] as? JsonArray)?.filterIsInstance<JsonObject>()
            ?: raise(SiteError.Missing(url, "folder nodes"))
        val byHandle = nodes.mapNotNull { node ->
            node["h"]?.jsonPrimitive?.contentOrNull?.let { it to node }
        }.toMap()
        val byParent = nodes.groupBy { it["p"]?.jsonPrimitive?.contentOrNull }
        val files = mutableListOf<MegaFile>()
        val seen = mutableSetOf<String>()
        val stack = ArrayDeque<Pair<JsonObject, IntArray>>()
        for (node in nodes) {
            val parent = node["p"]?.jsonPrimitive?.contentOrNull
            if (parent == null || parent !in byHandle) stack.addLast(node to folderKey)
        }
        while (stack.isNotEmpty()) {
            val [node, parentKey] = stack.removeLast()
            val handle = node["h"]?.jsonPrimitive?.contentOrNull ?: continue
            if (!seen.add(handle)) continue
            val [name, key8] = megaNodeInfo(node, parentKey) ?: continue
            if (node["t"]?.jsonPrimitive?.intOrNull == 0) {
                files += MegaFile(handle, name, key8)
            } else {
                byParent[handle]?.forEach { child -> stack.addLast(child to folderKey) }
            }
        }
        val selectionKind: String
        val selectionHandle: String
        if (fragment.startsWith("F!")) {
            selectionKind = "file"
            selectionHandle = fragment.split('!').getOrNull(3).orEmpty()
        } else {
            val selection = fragment.substringAfter('/', "").trim('/')
            selectionKind = selection.substringBefore('/')
            selectionHandle = selection.substringAfter('/', "")
        }
        if (selectionKind == "file") {
            files.firstOrNull { it.handle == selectionHandle }?.let { file ->
                val direct = nodeUrl(id, file.handle)
                    ?: raise(SiteError.Unavailable(url, "folder node"))
                return streamMega(direct, file.key8, sink)
            }
        }
        val candidates = files.filter { file ->
            (selectionKind != "folder" || selectionHandle.isEmpty() ||
                    inSubtree(file.handle, selectionHandle, byHandle)) &&
                    isArchiveName(file.name) && !isResourceName(file.name)
        }
        ensure(candidates.isNotEmpty()) { SiteError.Missing(url, "archive in folder") }
        logger.debug { "Mega: archives ${candidates.map { it.name }}" }
        val chosen = candidates.take(8).maxByOrNull {
            either { nodeSize(id, it.handle) }.getOrNull() ?: 0L
        } ?: candidates.first()
        val direct = nodeUrl(id, chosen.handle)
            ?: raise(SiteError.Unavailable(url, "folder node"))
        logger.info { "Mega: selected ${chosen.name}" }
        streamMega(direct, chosen.key8, sink)
    }

    context(_: Raise<MapDownloaderError>)
    private suspend fun api(parameters: String, body: String): JsonArray {
        val sequence = Random.nextInt(100_000_000, 1_000_000_000)
        return postJson(Url("$API?id=$sequence&$parameters"), body) as? JsonArray
            ?: raise(SiteError.InvalidResponse(API, "unexpected response"))
    }

    context(_: Raise<MapDownloaderError>)
    private suspend fun nodeSize(folder: String, handle: String): Long {
        val response = api("n=$folder", """[{"a":"g","g":1,"n":"$handle"}]""")
        val node = response.firstOrNull() as? JsonObject ?: return 0
        return node["s"]?.jsonPrimitive?.longOrNull ?: 0
    }

    context(_: Raise<MapDownloaderError>)
    private suspend fun nodeUrl(folder: String, handle: String): Url? {
        val response = api("n=$folder", """[{"a":"g","g":1,"n":"$handle"}]""")
        val node = response.firstOrNull() as? JsonObject ?: return null
        return node["g"]?.jsonPrimitive?.contentOrNull?.let {
            try {
                Url(it)
            } catch (_: Exception) {
                null
            }
        }
    }

    context(_: Raise<MapDownloaderError>)
    private suspend fun streamMega(url: Url, key8: IntArray, sink: Sink) {
        val key = a32Bytes(megaContentKey(key8))
        val iv = ByteArray(16)
        a32Bytes(key8.copyOfRange(4, 6)).copyInto(iv)
        guarded(url) {
            globalHttpClient.prepareRequest(url) {
                headers { appendAll(FILE_HEADERS) }
                timeout {
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    socketTimeoutMillis = 60_000
                }
            }.execute { response ->
                ensureSuccess(url, response)
                val decrypting = aesCtrDecryptingSink(
                    key,
                    iv,
                    NonClosingRawSink(sink.asKotlinxIoRawSink())
                )
                try {
                    response.bodyAsChannel().readTo(decrypting)
                    decrypting.close()
                } catch (t: Throwable) {
                    val _ = runCatching { decrypting.close() }
                    throw t
                }
            }
        }
    }
}

@Suppress("ArrayInDataClass")
private data class MegaFile(val handle: String, val name: String, val key8: IntArray)

private fun inSubtree(handle: String, ancestor: String, nodes: Map<String, JsonObject>): Boolean {
    var current: String? = handle
    val visited = mutableSetOf<String>()
    while (current != null) {
        if (current == ancestor) return true
        if (!visited.add(current)) return false
        current = nodes[current]?.get("p")?.jsonPrimitive?.contentOrNull
    }
    return false
}

private val MEGA_BASE64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

context(_: Raise<MapDownloaderError>)
private fun megaDecode(url: Url, value: String): ByteArray = try {
    MEGA_BASE64.decode(value)
} catch (_: IllegalArgumentException) {
    raise(SiteError.InvalidUrl(url.toString(), "invalid base64"))
}

internal fun megaKey(link: Url, fragment: String): String =
    if ("#!" in link.toString()) fragment.substringAfterLast('!') else fragment

internal fun megaFolderKey(link: Url, fragment: String): String =
    if ("#F!" in link.toString()) fragment.split('!').getOrNull(2).orEmpty()
    else fragment.substringBefore('/')

internal fun megaContentKey(key8: IntArray): IntArray = intArrayOf(
    key8[0] xor key8[4],
    key8[1] xor key8[5],
    key8[2] xor key8[6],
    key8[3] xor key8[7]
)

internal fun megaA32(bytes: ByteArray): IntArray {
    val size = (bytes.size + 3) / 4
    val padded = bytes.copyOf(size * 4)
    return IntArray(size) { index ->
        val offset = index * 4
        ((padded[offset].toInt() and 0xff) shl 24) or
                ((padded[offset + 1].toInt() and 0xff) shl 16) or
                ((padded[offset + 2].toInt() and 0xff) shl 8) or
                (padded[offset + 3].toInt() and 0xff)
    }
}

internal fun a32Bytes(values: IntArray): ByteArray {
    val bytes = ByteArray(values.size * 4)
    values.forEachIndexed { index, value ->
        val offset = index * 4
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }
    return bytes
}

private fun megaNodeInfo(node: JsonObject, folderKey: IntArray): Pair<String, IntArray>? {
    val keyText = node["k"]?.jsonPrimitive?.contentOrNull ?: return null
    val encodedAttrs = node["a"]?.jsonPrimitive?.contentOrNull ?: return null
    val isFile = node["t"]?.jsonPrimitive?.intOrNull == 0
    val entries = keyText.split('/').mapNotNull { entry ->
        entry.substringAfter(':', "").takeIf { it.isNotEmpty() }
    }
    for (encodedKey in entries) {
        try {
            val key8 = megaA32(aesEcbDecrypt(a32Bytes(folderKey), MEGA_BASE64.decode(encodedKey)))
            if (key8.size < 4 || (isFile && key8.size < 8)) continue
            val attrKey = if (isFile) megaContentKey(key8) else key8.copyOfRange(0, 4)
            val attrs = aesCbcDecrypt(a32Bytes(attrKey), ByteArray(16), MEGA_BASE64.decode(encodedAttrs))
                .decodeToString()
                .trimEnd('\u0000')
            if (!attrs.startsWith("MEGA")) continue
            val name = Json.parseToJsonElement(attrs.substring(4))
                .jsonObject["n"]?.jsonPrimitive?.contentOrNull ?: continue
            return name to key8
        } catch (_: Exception) {
        }
    }
    return null
}

private val MEGA_FILE_ID = Regex2("""/(?:file|folder)/([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE)
private val MEGA_LEGACY_FILE_ID = Regex2("""#!([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE)
private val MEGA_FOLDER_ID = Regex2("""/folder/([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE)
private val MEGA_LEGACY_FOLDER_ID = Regex2("""#F!([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE)
