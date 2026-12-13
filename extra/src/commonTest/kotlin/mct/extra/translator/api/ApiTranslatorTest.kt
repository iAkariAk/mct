package mct.extra.translator.api

import arrow.core.raise.recover
import io.kotest.assertions.arrow.core.shouldNotRaise
import io.kotest.core.spec.style.FreeSpec
import mct.Logger

class ApiTranslatorTest : FreeSpec({
    context(Logger.Console()) {
        suspend fun testEngineShouldWork(engine: TranslationApi) {
            shouldNotRaise {
                recover(
                    block = {
                        val translated = engine.translate(
                            "我能吞下玻璃而不伤身体",
                            "滚滚长江东逝水"
                        )
                        println("$engine $translated")
                    },
                    recover = {
                        if (it !is Prohibited && it !is RetryTooMuch) {
                            raise(it)
                        }
                        println("Skip $engine because: $it")
                    }
                )
            }
        }

        "Google" {
            testEngineShouldWork(
                GoogleTranslation(
                    sourceLanguage = "auto",
                    targetLanguage = "en"
                )
            )
        }

        "AjaxGoogle" {
            testEngineShouldWork(
                AjaxGoogleTranslation(
                    sourceLanguage = "auto",
                    targetLanguage = "en"
                )
            )
        }

        "Microsoft" {
            testEngineShouldWork(
                MicrosoftTranslation(
                    sourceLanguage = "auto",
                    targetLanguage = "en"
                )
            )
        }
    }
})