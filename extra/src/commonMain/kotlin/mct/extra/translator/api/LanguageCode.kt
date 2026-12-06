package mct.extra.translator.api

internal enum class EngineLanguage {
    Google,
    AjaxGoogle,
    Microsoft,
    Azure,
    DeeplSource,
    DeeplTarget,
    Youdao,
    Baidu,
    Alibaba,
    MTranServer,
}

internal fun String.toLanguageCode(engine: EngineLanguage): String {
    val code = normalizeLanguageCode()
    return when (engine) {
        EngineLanguage.Google -> googleLanguage(code)
        EngineLanguage.AjaxGoogle -> googleLanguage(code)
        EngineLanguage.Microsoft -> microsoftLanguage(code)
        EngineLanguage.Azure -> microsoftLanguage(code)
        EngineLanguage.DeeplSource -> deeplSourceLanguage(code)
        EngineLanguage.DeeplTarget -> deeplTargetLanguage(code)
        EngineLanguage.Youdao -> youdaoLanguage(code)
        EngineLanguage.Baidu -> baiduLanguage(code)
        EngineLanguage.Alibaba -> alibabaLanguage(code)
        EngineLanguage.MTranServer -> mtranLanguage(code)
    }
}

internal fun String?.toSourceLanguageCode(engine: EngineLanguage): String? {
    val value = this?.trim() ?: return null
    if (value.isEmpty() || value.equals("auto", true) || value.equals("auto-detect", true)) return null
    return value.toLanguageCode(engine)
}

private val WHOLE_ALIASES = mapOf(
    "zh-chs" to "zh-CN",
    "zh-cht" to "zh-TW",
    "iw" to "he",
    "in" to "id",
    "jw" to "jv",
    "tl" to "fil",
)

private val LANGUAGE_ALIASES = mapOf(
    "iw" to "he",
    "in" to "id",
    "jw" to "jv",
    "tl" to "fil",
)

private fun String.normalizeLanguageCode(): String {
    val value = trim().replace('_', '-')
    val lower = value.lowercase()
    WHOLE_ALIASES[lower]?.let { return it }
    val parts = value.split('-').filter(String::isNotEmpty)
    if (parts.isEmpty()) return value
    val language = LANGUAGE_ALIASES[parts[0].lowercase()] ?: parts[0].lowercase()
    if (parts.size == 1) return language
    return buildString {
        append(language)
        for (part in parts.drop(1)) {
            append('-')
            when {
                part.length == 4 -> append(part.lowercase().replaceFirstChar { it.uppercaseChar() })
                part.length == 2 || (part.length == 3 && part.all(Char::isDigit)) -> append(part.uppercase())
                else -> append(part.lowercase())
            }
        }
    }
}

private fun String.primaryLanguage(): String = substringBefore('-')

private fun isSimplifiedChinese(code: String): Boolean =
    code == "zh" || code == "zh-CN" || code == "zh-SG" || code.startsWith("zh-Hans")

private fun isTraditionalChinese(code: String): Boolean =
    code == "zh-TW" || code == "zh-HK" || code == "zh-MO" || code.startsWith("zh-Hant")

private fun googleLanguage(code: String): String {
    val primary = code.primaryLanguage()
    return when {
        isSimplifiedChinese(code) -> "zh-CN"
        isTraditionalChinese(code) -> "zh-TW"
        primary == "he" -> "iw"
        primary == "jv" -> "jw"
        primary == "fil" -> "tl"
        primary == "no" || primary == "nb" -> "no"
        primary == "pt" -> "pt"
        code == "sr-Latn" || code == "sr-Cyrl" -> "sr"
        else -> primary
    }
}

private fun microsoftLanguage(code: String): String {
    val primary = code.primaryLanguage()
    return when {
        isSimplifiedChinese(code) -> "zh-Hans"
        isTraditionalChinese(code) -> "zh-Hant"
        code == "pt-PT" -> "pt-PT"
        primary == "pt" -> "pt"
        code == "en-US" || code == "en-GB" -> "en"
        primary == "hmn" -> "mww"
        primary == "mn" -> "mn-Mong"
        primary == "ckb" -> "ku"
        primary == "fil" -> "fil"
        primary == "he" -> "he"
        primary == "yue" -> "yue"
        primary == "lzh" -> "lzh"
        primary == "nb" || primary == "no" -> "nb"
        code == "sr-Latn" || code == "sr-Cyrl" -> "sr"
        else -> primary
    }
}

private fun deeplSourceLanguage(code: String): String = when {
    isSimplifiedChinese(code) || isTraditionalChinese(code) -> "ZH"
    code.primaryLanguage() == "pt" -> "PT"
    code.primaryLanguage() == "en" -> "EN"
    code.primaryLanguage() == "nb" || code.primaryLanguage() == "no" -> "NB"
    else -> code.primaryLanguage().uppercase()
}

private fun deeplTargetLanguage(code: String): String = when {
    isSimplifiedChinese(code) -> "ZH-HANS"
    isTraditionalChinese(code) -> "ZH-HANT"
    code == "en-US" -> "EN-US"
    code == "en-GB" -> "EN-GB"
    code == "en" -> "EN"
    code == "pt-BR" -> "PT-BR"
    code == "pt" || code == "pt-PT" -> "PT-PT"
    code.primaryLanguage() == "nb" || code.primaryLanguage() == "no" -> "NB"
    else -> code.primaryLanguage().uppercase()
}

private fun youdaoLanguage(code: String): String = when {
    isSimplifiedChinese(code) -> "zh-CHS"
    isTraditionalChinese(code) -> "zh-CHT"
    else -> code.primaryLanguage()
}

private val BAIDU_LANGUAGE_CODES = mapOf(
    "af" to "afr",
    "sq" to "alb",
    "am" to "amh",
    "ar" to "ara",
    "hy" to "arm",
    "az" to "aze",
    "eu" to "baq",
    "be" to "bel",
    "bn" to "ben",
    "bs" to "bos",
    "bg" to "bul",
    "ca" to "cat",
    "hr" to "hrv",
    "da" to "dan",
    "eo" to "epo",
    "et" to "est",
    "fil" to "fil",
    "fi" to "fin",
    "fr" to "fra",
    "fy" to "fry",
    "gl" to "glg",
    "ka" to "geo",
    "gu" to "guj",
    "he" to "heb",
    "is" to "ice",
    "ga" to "gle",
    "ja" to "jp",
    "kn" to "kan",
    "km" to "khm",
    "rw" to "kin",
    "ko" to "kor",
    "ku" to "kur",
    "la" to "lat",
    "lv" to "lav",
    "lt" to "lit",
    "mk" to "mac",
    "ms" to "may",
    "mt" to "mlt",
    "my" to "bur",
    "ml" to "mal",
    "ne" to "nep",
    "no" to "nor",
    "nb" to "nor",
    "fa" to "per",
    "pa" to "pan",
    "ro" to "rom",
    "sr" to "srp",
    "si" to "sin",
    "sk" to "sk",
    "sl" to "slo",
    "so" to "som",
    "es" to "spa",
    "sw" to "swa",
    "sv" to "swe",
    "tg" to "tgk",
    "ta" to "tam",
    "te" to "tel",
    "uk" to "ukr",
    "ur" to "urd",
    "vi" to "vie",
    "cy" to "wel",
    "xh" to "xho",
)

private fun baiduLanguage(code: String): String {
    val primary = code.primaryLanguage()
    return when {
        isSimplifiedChinese(code) -> "zh"
        isTraditionalChinese(code) -> "cht"
        primary == "yue" -> "yue"
        primary == "lzh" -> "wyw"
        else -> BAIDU_LANGUAGE_CODES[primary] ?: primary
    }
}

private fun alibabaLanguage(code: String): String {
    val primary = code.primaryLanguage()
    return when {
        isSimplifiedChinese(code) -> "zh"
        isTraditionalChinese(code) -> "zh-tw"
        primary == "hr" -> "hbs"
        primary == "yue" -> "yue"
        primary == "fil" -> "fil"
        primary == "he" -> "he"
        else -> primary
    }
}

private fun mtranLanguage(code: String): String {
    val primary = code.primaryLanguage()
    return when {
        isSimplifiedChinese(code) -> "zh-Hans"
        isTraditionalChinese(code) -> "zh-Hant"
        primary == "nb" || primary == "no" -> "nb"
        else -> primary
    }
}
