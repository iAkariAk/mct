package mct.gui.service.core

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import mct.Env
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class ProjectConfigTest : FunSpec({
    test("editing a project preserves literal AI environment references") {
        val fs = FakeFileSystem()
        val env = Env(fs)
        val root = "/project".toPath()
        fs.createDirectories(root)
        fs.write(root / "mct.toml") {
            writeUtf8(
                """
                name = "test"
                [ai]
                api_url = "@MCT_TEST_URL"
                token = "@MCT_TEST_TOKEN"
                model = "@MCT_TEST_MODEL"
            """.trimIndent()
            )
        }
        val config = readProjectConfigFile(env, root)
        writeProjectConfigFile(env, root, config.copy(name = "renamed"))
        val updated = readProjectConfigFile(env, root)
        updated.name shouldBe "renamed"
        with(updated.ai) {
            listOf(apiUrl, token, model) shouldBe listOf("@MCT_TEST_URL", "@MCT_TEST_TOKEN", "@MCT_TEST_MODEL")
        }
        fs.checkNoOpenFiles()
    }
})
