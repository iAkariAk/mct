package mct.extra.download.map

import arrow.core.raise.Raise
import io.kotest.assertions.arrow.core.shouldNotRaise
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.http.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mct.Logger
import mct.LoggerHolder
import okio.Buffer
import okio.Sink

private fun downloader(url: String): MapDownloader<*> =
    shouldNotRaise { MapDownloader.create(Url(url)) }.shouldNotBeNull()

class DownloaderTest : FreeSpec({
    val tsbUrl = Url("https://www.ctmmaps.com/map/the_sky_blessing")

    "create downloader" {
        shouldNotRaise {
            val downloader = MapDownloader.create(tsbUrl)
            downloader.shouldNotBeNull()
            downloader.shouldBeInstanceOf<CtmMaps>()
        }
    }

    "create downloader with config keyed by domain alias" {
        val config = NoConfig
        shouldNotRaise {
            val downloader = MapDownloader.create(tsbUrl, mapOf("www.ctmmaps.com" to config))
            downloader.shouldNotBeNull().shouldBeInstanceOf<CtmMaps>()
            downloader.config shouldBe config
        }
    }

    "get inner url from ctmmaps" {
        val ctmmaps = CtmMaps()
        val innerUrl = shouldNotRaise { ctmmaps.getInnerUrl(tsbUrl) }
        innerUrl.toString() shouldStartWith
                "https://github.com/Sequex/TheSkyBlessing-Localized-Release/releases/download/"
    }

    "registry" - {
        "mediafire" {
            downloader("https://www.mediafire.com/file/KEY/x.zip/file").shouldBeInstanceOf<MediaFire>()
        }
        "google drive file" {
            downloader("https://drive.google.com/file/d/1358QvJlZ3w2_1RkMNwGb8ZI5LdzOLxh4/view")
                .shouldBeInstanceOf<GoogleDrive>()
        }
        "google drive folder" {
            downloader("https://drive.google.com/drive/folders/CCCCCCCCCCCCCCCCCCCC")
                .shouldBeInstanceOf<GoogleDrive>()
        }
        "dropbox" {
            downloader("https://www.dropbox.com/scl/fi/abc/x.zip?dl=0").shouldBeInstanceOf<Dropbox>()
        }
        "mega" {
            downloader("https://mega.nz/file/AAAA#BBBB").shouldBeInstanceOf<Mega>()
        }
        "ctm repository" {
            downloader("https://ctmrepository.com/download.php?id=1").shouldBeInstanceOf<CtmRepository>()
        }
        "ctm repository cdn" {
            downloader("https://maps.ctmrepository.com/x.zip").shouldBeInstanceOf<DirectFile>()
        }
        "short link" {
            downloader("https://tinyurl.com/abc").shouldBeInstanceOf<ShortLink>()
        }
        "github" {
            downloader("https://github.com/o/r/releases/download/v1/x.zip").shouldBeInstanceOf<GitHub>()
        }
        "minecraftmaps" {
            downloader("https://www.minecraftmaps.com/47828-a-fracture-in-time")
                .shouldBeInstanceOf<MinecraftMaps>()
        }
        "minecraft-mcworld" {
            downloader("https://minecraft-mcworld.com/280057/")
                .shouldBeInstanceOf<MinecraftMcWorld>()
        }
        "crowdford" {
            downloader("https://www.crowdford.com/maps/bitfield").shouldBeInstanceOf<Crowdford>()
        }
        "planetminecraft" {
            downloader("https://www.planetminecraft.com/project/x/")
                .shouldBeInstanceOf<PlanetMinecraft>()
        }
        "curseforge" {
            downloader("https://www.curseforge.com/minecraft/worlds/x")
                .shouldBeInstanceOf<CurseForge>()
        }
        "getuploader subdomain" {
            downloader("https://ux.getuploader.com/user/download/4").shouldBeInstanceOf<GetUploader>()
        }
        "lanzou" {
            downloader("https://www.lanzoue.com/abc").shouldBeInstanceOf<Lanzou>()
        }
        "itch subdomain" {
            downloader("https://someone.itch.io/map").shouldBeInstanceOf<ItchIo>()
        }
        "forum" {
            downloader("https://www.minecraftforum.net/threads/x").shouldBeInstanceOf<ForumPage>()
        }
        "youtube" {
            downloader("https://www.youtube.com/redirect?q=https%3A%2F%2Fwww.mediafire.com%2Ffile%2Fa%2Fb.zip")
                .shouldBeInstanceOf<YouTube>()
        }
        "closed" {
            downloader("https://discord.com/channels/1/2/3").shouldBeInstanceOf<ClosedSite>()
        }
    }

    "mediafire" - {
        "download button" {
            val html = "<a id=\"downloadButton\" class=\"input popsok\" " +
                    "href=\"https://download1.mediafire.com/abc/File.zip\">x</a>"
            parseMediaFire(html).toString() shouldBe "https://download1.mediafire.com/abc/File.zip"
        }
        "scrambled url" {
            val html = "<div id=\"x\" data-scrambled-url=\"" +
                    "aHR0cHM6Ly9kb3dubG9hZDIubWVkaWFmaXJlLmNvbS9kL0ZpbGUuemlw\"></div>"
            parseMediaFire(html).toString() shouldBe "https://download2.mediafire.com/d/File.zip"
        }
    }

    "google drive" - {
        "file id" {
            val id = driveFileId(Url("https://drive.google.com/file/d/1358QvJlZ3w2_1RkMNwGb8ZI5LdzOLxh4/view"))
            id shouldBe "1358QvJlZ3w2_1RkMNwGb8ZI5LdzOLxh4"
        }
        "file url" {
            driveFileUrl("abc").toString() shouldContain "confirm=t"
        }
        "folder listing" {
            val html = "<div class=\"flip-entry\" id=\"entry-AAAAAAAAAAAAAAAAAAAA\" role=\"link\">" +
                    "<a href=\"https://drive.google.com/file/d/AAAAAAAAAAAAAAAAAAAA/view?usp=drive_web\">" +
                    "<div class=\"flip-entry-visual\"><img src=\"x\"></div>" +
                    "<div class=\"flip-entry-title\">Map v1.zip</div></a></div>" +
                    "<div class=\"flip-entry\" id=\"entry-BBBBBBBBBBBBBBBBBBBB\" role=\"link\">" +
                    "<a href=\"https://drive.google.com/drive/folders/BBBBBBBBBBBBBBBBBBBB\">" +
                    "<div class=\"flip-entry-title\">Beta</div></a></div>"
            val [files, dirs] = parseDriveFolder(html)
            files shouldBe listOf("AAAAAAAAAAAAAAAAAAAA" to "Map v1.zip")
            dirs shouldBe listOf("BBBBBBBBBBBBBBBBBBBB")
        }
    }

    "dropbox" - {
        "dl=0" {
            dropboxDirect(Url("https://www.dropbox.com/scl/fi/abc/x.zip?dl=0")).toString() shouldBe
                    "https://www.dropbox.com/scl/fi/abc/x.zip?dl=1"
        }
        "no query" {
            dropboxDirect(Url("https://www.dropbox.com/scl/fi/abc/x.zip")).toString() shouldBe
                    "https://www.dropbox.com/scl/fi/abc/x.zip?dl=1"
        }
    }

    "ctm repository" {
        val html = "<a href=\"/map_dl/Some%20Map.zip\">dl</a>" +
                "<a href=\"/map_dl/RP.zip\">rp</a>"
        parseCtmRepository(html).map(Url::toString) shouldBe listOf(
            "https://ctmrepository.com/map_dl/Some%20Map.zip",
            "https://ctmrepository.com/map_dl/RP.zip"
        )
    }

    "github" - {
        "release fragment" {
            val html = "<include-fragment src=\"/o/r/refs?tag_name=v1\"></include-fragment>" +
                    "<include-fragment src=\"/o/r/releases/expanded_assets/v1\"></include-fragment>"
            githubReleaseFragment(html).toString() shouldBe
                    "https://github.com/o/r/releases/expanded_assets/v1"
        }
        "assets" {
            val html = "<a href=\"/o/r/releases/download/v1.2/Map.zip\">Map.zip</a>" +
                    "<a href=\"/o/r/releases/download/v1.2/src.tar.gz\">src</a>"
            parseGitHubAssets(html, "o/r").map(Url::toString) shouldBe listOf(
                "https://github.com/o/r/releases/download/v1.2/Map.zip",
                "https://github.com/o/r/releases/download/v1.2/src.tar.gz"
            )
        }
        "prefer map over resource pack" {
            val assets = listOf(
                "https://github.com/o/r/releases/download/v1/resourcepack.zip",
                "https://github.com/o/r/releases/download/v1/SomeWorld.zip",
                "https://github.com/o/r/releases/download/v1/src.tar.gz"
            ).map(::Url)
            pickGitHubAsset(assets).toString() shouldBe
                    "https://github.com/o/r/releases/download/v1/SomeWorld.zip"
        }
        "skip resource pack without map keyword" {
            val assets = listOf(
                "https://github.com/o/r/releases/download/v1/resourcepack.zip",
                "https://github.com/o/r/releases/download/v1/necropolis.zip"
            ).map(::Url)
            pickGitHubAsset(assets).toString() shouldBe
                    "https://github.com/o/r/releases/download/v1/necropolis.zip"
        }
        "prefer mcworld over unrelated zip" {
            val assets = listOf(
                "https://github.com/o/r/releases/download/v1/patch.zip",
                "https://github.com/o/r/releases/download/v1/world.mcworld"
            ).map(::Url)
            pickGitHubAsset(assets).toString() shouldBe
                    "https://github.com/o/r/releases/download/v1/world.mcworld"
        }
    }

    "forum candidates" - {
        "priority and absolute links" {
            val html = """
                <p>download: <a href="https://www.mediafire.com/file/KEY123/Necrotic.zip/file">mf</a></p>
                <img src="https://example.com/shot.png">
                <a href="/files/local-map.zip">mirror</a>
            """
            val candidates = extractForumCandidates(html, Url("https://forum.example/thread/1"))
            val kinds = candidates.map { it.first }
            kinds shouldContain "mediafire"
            kinds shouldContain "zip"
            (kinds.indexOf("mediafire") < kinds.indexOf("zip")) shouldBe true
            candidates.map { it.second.toString() } shouldContain
                    "https://forum.example/files/local-map.zip"
        }
        "linkout" {
            val link = "https://www.minecraftforum.net/linkout?remoteUrl=" +
                    "https%253a%252f%252fdrive.google.com%252fopen%253fid%253d1ltCkqHT8FZFixfl"
            val remote = Url(link).parameters["remoteUrl"].shouldNotBeNull()
            percentDecode(remote) shouldBe
                    "https://drive.google.com/open?id=1ltCkqHT8FZFixfl"
        }
    }

    "youtube" {
        youtubeTarget(
            Url("https://www.youtube.com/redirect?q=https%3A%2F%2Fwww.mediafire.com%2Ffile%2Fa%2Fb.zip")
        ).toString() shouldBe "https://www.mediafire.com/file/a/b.zip"
        youtubeTarget(Url("https://www.youtube.com/watch?v=abc")) shouldBe null
    }

    "minecraftmaps" {
        val page = "x\\\"map\\\":{\\\"id\\\":4986,\\\"slug\\\":\\\"a-fracture-in-time\\\"," +
                "\\\"joomlaId\\\":47828}y\\\"versions\\\":[{\\\"id\\\":6878}]z"
        parseMinecraftMapsId(page) shouldBe "4986"
    }

    "crowdford" {
        parseCrowdfordId("<a onclick=\"redirectDownload(119)\">x</a>") shouldBe "119"
    }

    "minecraft-mcworld" {
        val page = "<div class=\"download-bt file-download\" " +
                "onclick=\"download_bt_func(280057,0)\">ダウンロード<br>(zip)  [DL:187]</div>"
        parseMcWorldDownload(page) shouldBe ("280057" to "0")
        val multi = "<div class=\"download-bt file-download\" " +
                "onclick=\"download_bt_func(278077,0)\">ダウンロード<br>(zip) [DL:480]</div>" +
                "<div class=\"download-bt file-download-mc\" " +
                "onclick=\"download_bt_func(278077,1)\">ダウンロード<br>(mcworld) [DL:2089]</div>" +
                "<div class=\"download-bt file-else\" " +
                "onclick = \"download_bt_func(278077,4)\">追加ファイル:<br>(zip) [DL:133]</div>"
        parseMcWorldDownload(multi) shouldBe ("278077" to "0")
        val additionalOnlyZip = "<div class=\"download-bt file-download-mc\" " +
                "onclick=\"download_bt_func(278077,1)\">ダウンロード<br>(mcworld) [DL:2089]</div>" +
                "<div class=\"download-bt file-else\" " +
                "onclick=\"download_bt_func(278077,4)\">追加ファイル:<br>(zip) [DL:133]</div>"
        parseMcWorldDownload(additionalOnlyZip) shouldBe ("278077" to "1")
        val external = "<div class=\"download-bt link-download-mc\" " +
                "onclick=\"download_bt_func(280779,3)\">ダウンロード(mcworld)  [DL:105]" +
                "<br><span>移動先 https://drive.google.com/file/d/1/view</span></div>"
        parseMcWorldDownload(external) shouldBe ("280779" to "3")
        parseMcWorldDownload("<div></div>") shouldBe null
    }

    "getuploader" {
        val page = "<form method=\"post\"><input type=\"hidden\" name=\"token\" " +
                "value=\"6b13-test\"><input name=\"yes\" value=\"x\"></form>"
        parseGetUploaderToken(page) shouldBe "6b13-test"
        val response = "<meta http-equiv=\"refresh\" content=\"6;URL=https://downloadx.getuploader.com/g/" +
                "6b13&#45;test/user/4/devil%20world.zip\">"
        parseMetaRefresh(response).toString() shouldBe
                "https://downloadx.getuploader.com/g/6b13-test/user/4/devil%20world.zip"
    }

    "lanzou" - {
        "signature" {
            val html = "<script>var isngis = ''; var isngis = 'SIGN123';" +
                    " url : 'https://apifile2.woozooo.com/ajaxfile.php?file=327398939',"
            val parsed = parseLanzou(html, Url("https://www.lanzou.com/abc"))!!
            parsed.first.toString() shouldBe
                    "https://apifile2.woozooo.com/ajaxfile.php?file=327398939"
            parsed.second shouldBe "SIGN123"
        }
        "direct url" {
            val data = Json.parseToJsonElement("""{"dom":"https://d","url":"abc"}""").jsonObject
            lanzouDirect(data) shouldBe "https://d/file/abc"
        }
        "password protected" {
            val data = Json.parseToJsonElement("""{"dom":"https://d","url":0,"inf":"password"}""").jsonObject
            lanzouDirect(data) shouldBe null
        }
    }

    "itch" {
        val html = "<form><input type=\"hidden\" name=\"csrf_token\" value=\"CSRF\"></form>" +
                "<div data-upload_id=\"42\"></div>"
        parseItchIo(html) shouldBe ("CSRF" to "42")
    }

    "curseforge" {
        val html = "<a href=\"/files/1234567/whatever\">Map World.zip</a>"
        parseCurseForge(html) shouldBe ("1234567" to "Map World.zip")
    }

    "planetminecraft" {
        val html = "<a class=\"third-party-download\" " +
                "title=\"Download from third-party: https://www.mediafire.com/file/a/b.zip/file\">x</a>"
        parsePlanetMinecraft(html).toString() shouldBe "https://www.mediafire.com/file/a/b.zip/file"
    }

    "url" - {
        "root relative" {
            absoluteUrl(Url("https://forum.example/thread/1"), "/files/x.zip").toString() shouldBe
                    "https://forum.example/files/x.zip"
        }
        "directory relative" {
            absoluteUrl(Url("https://forum.example/thread/1"), "files/x.zip").toString() shouldBe
                    "https://forum.example/thread/files/x.zip"
        }
    }

    "retry" {
        shouldNotRaise {
            context(Logger.None) {
                val buffer = Buffer()
                val attempts = listOf(
                    object : DownloadAttempt {
                        override val url = Url("https://example.com/first.zip")

                        context(_: Raise<MapDownloaderError>, _: LoggerHolder)
                        override suspend fun download(sink: Sink) {
                            error("first")
                        }
                    },
                    object : DownloadAttempt {
                        override val url = Url("https://example.com/second.zip")

                        context(_: Raise<MapDownloaderError>, _: LoggerHolder)
                        override suspend fun download(sink: Sink) {
                            sink.write(Buffer().apply { writeUtf8("ok") }, 2)
                        }
                    }
                )
                firstDownloadSuccess(buffer, attempts)
                buffer.readUtf8() shouldBe "ok"
            }
        }
    }

    "do not append a retry to a partial download" {
        val target = Buffer()
        val attempt = object : DownloadAttempt {
            override val url = Url("https://example.com/partial.zip")

            context(_: Raise<MapDownloaderError>, _: LoggerHolder)
            override suspend fun download(sink: Sink) {
                sink.write(Buffer().apply { writeUtf8("partial") }, 7)
                error("interrupted")
            }
        }
        context(Logger.None) {
            arrow.core.raise.either {
                firstDownloadSuccess(target, listOf(attempt, attempt))
            }.isLeft() shouldBe true
        }
        target.readUtf8() shouldBe "partial"
    }

    "ctmmaps links" {
        val body = Json.parseToJsonElement(
            """{"download":null,"download_links":{"Mediafire":"https://www.mediafire.com/file/a/b.zip/file"}}"""
        ).jsonObject
        parseDownloadLinks(body).map(Url::toString) shouldBe listOf("https://www.mediafire.com/file/a/b.zip/file")
        val fallback = Json.parseToJsonElement(
            """{"download":"https://github.com/o/r/releases/download/v1/map.zip"}"""
        ).jsonObject
        parseDownloadLinks(fallback).map(Url::toString) shouldBe
                listOf("https://github.com/o/r/releases/download/v1/map.zip")
    }

    "mega" - {
        "legacy file key" {
            megaKey(Url("https://mega.nz/#!abc!xyz"), "!abc!xyz") shouldBe "xyz"
        }
        "legacy folder key" {
            megaFolderKey(Url("https://mega.nz/#F!abc!xyz"), "!abc!xyz") shouldBe "xyz"
        }
        "legacy folder key with selected file" {
            megaFolderKey(
                Url("https://mega.nz/#F!abc!xyz!fileH"),
                "F!abc!xyz!fileH"
            ) shouldBe "xyz"
        }
        "selected folder key" {
            megaFolderKey(Url("https://mega.nz/folder/abc#KEY/file/HANDLE"), "KEY/file/HANDLE") shouldBe "KEY"
        }
        "a32" {
            megaA32("01020304".hexToByteArray()).toList() shouldBe listOf(0x01020304)
        }
        "content key" {
            megaContentKey(intArrayOf(1, 2, 3, 4, 5, 6, 7, 8)).toList() shouldBe
                    listOf(4, 4, 4, 12)
        }
    }
})
