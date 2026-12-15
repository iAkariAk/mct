package mct.gui.service.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import mct.Env
import mct.gui.service.*
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class ExtractionServiceTest : FunSpec({
    test("repeated extractions produce the same JSON and preserve it on failure") {
        val fs = FakeFileSystem()
        val world = "/world".toPath()
        val pack = world / "datapacks/demo/data/demo/function"
        fs.createDirectories(pack)
        val level = ByteArrayOutputStream()
        GZIPOutputStream(level).use { it.write(byteArrayOf(10, 0, 0, 0)) }
        fs.write(world / "level.dat") { write(level.toByteArray()) }
        fs.write(pack / "test.mcfunction") { writeUtf8("say Hello world") }

        context(Env(fs)) {
            val output = "/out/extractions.json".toPath()
            val request = ExtractRequest(
                "/world", output.toString(), "datapack",
                PatternSnapshot(mapOf(PatternSlot.Nbt to PatternEntry("/unused", filtering = false))),
                prettyOutput = true,
            )
            val expected = extract(request)
            expected shouldBe ExtractSummary(1, 1, request.output)
            val json = fs.read(output) { readUtf8() }
            json shouldContain "Hello world"
            fs.delete(output)
            extract(request) shouldBe expected
            fs.read(output) { readUtf8() } shouldBe json

            shouldThrow<IllegalArgumentException> { extract(request.copy(mode = "cext")) }
            shouldThrow<IllegalStateException> { extract(request.copy(input = "/missing")) }
            fs.read(output) { readUtf8() } shouldBe json
            val region = request.copy(mode = "region", output = "/out/region.json")
            extract(region) shouldBe ExtractSummary(0, 0, region.output)
            fs.read(region.output.toPath()) { readUtf8() }.trim() shouldBe "[]"
            fs.checkNoOpenFiles()
        }
    }

    test("failed writes preserve the previous output and remove partial files") {
        val fs = FakeFileSystem()
        val target = "/out/result.json".toPath()
        writeAtomically(fs, target) { fs.write(it) { writeUtf8("previous") } }
        shouldThrow<IllegalStateException> {
            writeAtomically(fs, target) {
                fs.write(it) { writeUtf8("partial") }
                error("interrupted")
            }
        }
        fs.list("/out".toPath()) shouldBe listOf(target)
        fs.read(target) { readUtf8() } shouldBe "previous"
        fs.checkNoOpenFiles()
    }
})
