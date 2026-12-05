package mct.extra.download.map

import io.kotest.assertions.arrow.core.shouldNotRaise
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.http.*

class MapDownloaderTest : FreeSpec({
    val tsbUrl = Url("https://www.ctmmaps.com/map/the_sky_blessing")

    "Create Downloader" {
        shouldNotRaise {
            val downloader = MapDownloader.create(tsbUrl)
            downloader.shouldNotBeNull()
            downloader.shouldBeInstanceOf<CTMMaps>()
        }
    }

    "Create Downloader with config keyed by domain alias" {
        val config = CTMMapsConfig(configs = mapOf("ctmmaps.com" to CTMMapsConfig()))
        shouldNotRaise {
            val downloader = MapDownloader.create(tsbUrl, mapOf("www.ctmmaps.com" to config))
            downloader.shouldNotBeNull().shouldBeInstanceOf<CTMMaps>()
            downloader.config shouldBe config
        }
    }

    "Get inner url from CTMMaps" {
        val ctmmaps = CTMMaps()
        val innerUrl = ctmmaps.getInnerUrl(tsbUrl)
        innerUrl.toString() shouldStartWith "https://github.com/Sequex/TheSkyBlessing-Localized-Release/releases/download/"
    }
})