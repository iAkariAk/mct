package mct.extra.translator.api

import io.kotest.assertions.fail
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class LanguageCodeTest : StringSpec({
    "source language auto" {
        val engines = EngineLanguage.entries
        val failures = engines.mapNotNull { engine ->
            val cases = listOf(null, "", "auto", "AUTO", "auto-detect")
            cases.firstOrNull { it?.toSourceLanguageCode(engine) != null }
                ?.let { "auto value '$it' was not null for $engine" }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
        (null as String?).toSourceLanguageCode(EngineLanguage.Google) shouldBe null
    }

    "standard language codes map to engine codes" {
        data class Case(val code: String, val engine: EngineLanguage, val expected: String)
        val cases = listOf(
            Case("zh_cn", EngineLanguage.Google, "zh-CN"),
            Case("zh_cn", EngineLanguage.AjaxGoogle, "zh-CN"),
            Case("zh_cn", EngineLanguage.Microsoft, "zh-Hans"),
            Case("zh_cn", EngineLanguage.Azure, "zh-Hans"),
            Case("zh_cn", EngineLanguage.DeeplSource, "ZH"),
            Case("zh_cn", EngineLanguage.DeeplTarget, "ZH-HANS"),
            Case("zh_cn", EngineLanguage.Youdao, "zh-CHS"),
            Case("zh_cn", EngineLanguage.Baidu, "zh"),
            Case("zh_cn", EngineLanguage.Alibaba, "zh"),
            Case("zh_cn", EngineLanguage.MTranServer, "zh-Hans"),
            Case("zh-TW", EngineLanguage.Google, "zh-TW"),
            Case("zh-TW", EngineLanguage.Microsoft, "zh-Hant"),
            Case("zh-TW", EngineLanguage.DeeplTarget, "ZH-HANT"),
            Case("zh-TW", EngineLanguage.Youdao, "zh-CHT"),
            Case("zh-TW", EngineLanguage.Baidu, "cht"),
            Case("zh-TW", EngineLanguage.Alibaba, "zh-tw"),
            Case("zh-TW", EngineLanguage.MTranServer, "zh-Hant"),
            Case("zh-Hant", EngineLanguage.Microsoft, "zh-Hant"),
            Case("zh-CHT", EngineLanguage.Youdao, "zh-CHT"),
            Case("en-US", EngineLanguage.Google, "en"),
            Case("en-US", EngineLanguage.AjaxGoogle, "en"),
            Case("en-US", EngineLanguage.Microsoft, "en"),
            Case("en-US", EngineLanguage.Azure, "en"),
            Case("de-DE", EngineLanguage.Microsoft, "de"),
            Case("de-DE", EngineLanguage.Azure, "de"),
            Case("fr-FR", EngineLanguage.Microsoft, "fr"),
            Case("fr-FR", EngineLanguage.Azure, "fr"),
            Case("es-ES", EngineLanguage.Microsoft, "es"),
            Case("es-ES", EngineLanguage.Azure, "es"),
            Case("en-US", EngineLanguage.DeeplSource, "EN"),
            Case("en-US", EngineLanguage.DeeplTarget, "EN-US"),
            Case("en-US", EngineLanguage.Youdao, "en"),
            Case("en-US", EngineLanguage.Baidu, "en"),
            Case("en-US", EngineLanguage.Alibaba, "en"),
            Case("en-US", EngineLanguage.MTranServer, "en"),
            Case("ja", EngineLanguage.Google, "ja"),
            Case("ja", EngineLanguage.Microsoft, "ja"),
            Case("ja", EngineLanguage.DeeplTarget, "JA"),
            Case("ja", EngineLanguage.Youdao, "ja"),
            Case("ja", EngineLanguage.Baidu, "jp"),
            Case("ja", EngineLanguage.Alibaba, "ja"),
            Case("ja", EngineLanguage.MTranServer, "ja"),
            Case("ko", EngineLanguage.Baidu, "kor"),
            Case("fr", EngineLanguage.Baidu, "fra"),
            Case("fr", EngineLanguage.DeeplTarget, "FR"),
            Case("pt-BR", EngineLanguage.Google, "pt"),
            Case("pt-BR", EngineLanguage.Microsoft, "pt"),
            Case("pt-BR", EngineLanguage.DeeplSource, "PT"),
            Case("pt-BR", EngineLanguage.DeeplTarget, "PT-BR"),
            Case("pt-BR", EngineLanguage.Youdao, "pt"),
            Case("pt-BR", EngineLanguage.Baidu, "pt"),
            Case("pt-BR", EngineLanguage.Alibaba, "pt"),
            Case("pt-BR", EngineLanguage.MTranServer, "pt"),
            Case("pt-PT", EngineLanguage.Microsoft, "pt-PT"),
            Case("pt-PT", EngineLanguage.DeeplTarget, "PT-PT"),
            Case("he-IL", EngineLanguage.Google, "iw"),
            Case("he-IL", EngineLanguage.AjaxGoogle, "iw"),
            Case("he-IL", EngineLanguage.Microsoft, "he"),
            Case("he-IL", EngineLanguage.Azure, "he"),
            Case("he-IL", EngineLanguage.DeeplSource, "HE"),
            Case("he-IL", EngineLanguage.Baidu, "heb"),
            Case("he-IL", EngineLanguage.Alibaba, "he"),
            Case("no-NO", EngineLanguage.Google, "no"),
            Case("no-NO", EngineLanguage.Microsoft, "nb"),
            Case("no-NO", EngineLanguage.DeeplSource, "NB"),
            Case("no-NO", EngineLanguage.DeeplTarget, "NB"),
            Case("no-NO", EngineLanguage.MTranServer, "nb"),
            Case("sr-Latn", EngineLanguage.Google, "sr"),
            Case("sr-Latn", EngineLanguage.Microsoft, "sr"),
            Case("ZH_CN", EngineLanguage.Microsoft, "zh-Hans"),
        )
        val failures = cases.mapNotNull { case ->
            val actual = case.code.toLanguageCode(case.engine)
            if (actual != case.expected) {
                "${case.code} -> ${case.engine}: expected ${case.expected}, got $actual"
            } else null
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }
})
