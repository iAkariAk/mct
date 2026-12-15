@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalJsExport::class)

package mct.gui.service.web

import js.objects.unsafeJso
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.gui.service.*
import web.blob.text
import web.crypto.crypto
import web.fs.*
import web.navigator.navigator
import web.storage.getDirectory
import kotlin.io.encoding.Base64

private const val LEVEL =
    "H4sIAAAAAAAA/+NiYOBiYHFJLElkZuAGUWGpRcWZ+XkMDPzpzAzsZTCe114uBnaYHAcDp09qWWqOX2JuKgNLSWpxCQsDl09icUlATmJlagoDHAAArVzjFl4AAAA="
private const val FUNCTION = "datapacks/demo/data/demo/function/test.mcfunction"

private suspend fun FileSystemDirectoryHandle.mkdir(name: String) =
    getDirectoryHandle(name, unsafeJso { create = true })

private suspend fun FileSystemDirectoryHandle.removeTree(name: String) =
    removeEntry(name, unsafeJso { recursive = true })

private suspend fun FileSystemDirectoryHandle.readText(name: String) =
    getFileHandle(name).getFile().text()

@JsExport
fun testDirectoryWorker(worldUrl: String?) = CoroutineScope(Dispatchers.Default).promise {
    val storage = navigator.storage.getDirectory()
    val name = crypto.randomUUID()
    val root = storage.mkdir(name)
    val backend = WebGuiBackend({ _, _ -> }, {})
    try {
        WorkerClient.mount(root)
        check(runCatching { backend.readBytes("/../level.dat") }.isFailure)
        val source = root.mkdir("saves")
        val projects = root.mkdir("projects")
        check(browseDirectory("/").toSet() == setOf(DirectoryEntry("saves", true), DirectoryEntry("projects", true)))
        backend.checkBinaryAndCancellation()
        backend.writeMapImage("/saves/level.dat", Base64.decode(LEVEL))
        val functions = FUNCTION.substringBeforeLast('/').split('/').fold(source) { dir, part -> dir.mkdir(part) }
        for (text in listOf("Hello world", "Updated")) {
            backend.writeMapImage("/saves/$FUNCTION", "say $text".encodeToByteArray())
            check(functions.readText("test.mcfunction") == "say $text")
            val output = "/projects/result.json"
            check(backend.extract(ExtractRequest("/saves", output, "datapack")).textCount == 1)
            val json = projects.readText("result.json")
            val group = Json.parseToJsonElement(json).jsonArray.single().jsonObject
            check(group.getValue("extractions").jsonArray.single().jsonObject.getValue("content").jsonPrimitive.content == text)
            check(backend.readBytes(output).decodeToString() == json)
        }
        backend.writeMapImage("/value.json", """{"text":"example"}""".encodeToByteArray())
        backend.convert(ConvertRequest("/value.json", "/value.snbt", "json", "snbt", "none"))
        check("example" in root.readText("value.snbt"))
        for (engine in listOf("ai", "mt_tran_server")) backend.checkProject(projects, engine, worldUrl)
    } finally {
        WorkerClient.disconnect()
        storage.removeTree(name)
    }
    true.toJsBoolean()
}

private suspend fun WebGuiBackend.checkBinaryAndCancellation() = coroutineScope {
    val block = ByteArray(524_301) { it.toByte() }
    writeMapImage("/binary.dat", block)
    check(readBytes("/binary.dat").contentEquals(block))
    val read = async(start = CoroutineStart.UNDISPATCHED) { runCatching { readBytes("/binary.dat") } }
    cancelActive()
    check(read.await().exceptionOrNull()?.message == "已取消")
    check(browserPathExists("/binary.dat"))
}

private suspend fun WebGuiBackend.checkProject(projects: FileSystemDirectoryHandle, engine: String, worldUrl: String?) {
    val params = ProjectInitRequest("/projects", engine, "/saves", engine)
    val project = initProject(params)
    suspend fun read(path: String) = readBytes("$project/$path").decodeToString()
    suspend fun action(name: String) = runProjectAction(ProjectActionRequest(project, name))

    val config = readProjectConfig(project)
    check(config.name == engine)
    val edited = config.copy(ai = config.ai.copy(envToken = lazyOf("@MCT_TEST_SECRET")))
    writeProjectConfig(ProjectConfigWriteRequest(project, edited))
    val updated = readProjectConfig(project)
    check(updated.ai.token == "@MCT_TEST_SECRET")
    if (worldUrl != null && engine == "ai") {
        projects.getDirectoryHandle(engine).removeTree("src")
        check(!browserPathExists("$project/src"))
        val remote = updated.copy(mapInfo = updated.mapInfo.copy(source = worldUrl))
        writeProjectConfig(ProjectConfigWriteRequest(project, remote))
        action("download")
        check(runCatching { action("download") }.isFailure)
    }
    val toml = read("mct.toml")
    check((if (engine == "ai") "\"ai\"" else "\"MTranServer\"") in toml)
    check(runCatching { initProject(params) }.isFailure)
    check(read("mct.toml") == toml)
    check(read("src/$FUNCTION") == "say Updated")
    action("update")
    action("check")
    check("Updated" in read("missing.json"))
    writeProjectMappings(
        ProjectWriteRequest(
            project,
            "mappings.json",
            listOf(TextEntry("Updated", "Translated")),
            true
        )
    )
    action("build")
    check("Translated" in read("build/$FUNCTION"))
    check(read("src/$FUNCTION") == "say Updated")
    action("patch")
    check(readBytes("$project/$engine.mctp").isNotEmpty())
}
