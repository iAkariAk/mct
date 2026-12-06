package mct.dp.mcjson

import mct.MCTPattern
import mct.dp.DatapackExtractorForText
import mct.util.NonstandardJson

val MCJson = NonstandardJson(
    isLenient = true,
    allowTrailingComma = true,
    allowIllegalEscape = true,
    allowSingleQuote = true
)

internal fun MCJsonExtractor(
    pattern: MCTPattern,
) = DatapackExtractorForText("MCJson", "json") { sourcePath, filePath, text ->
    extractTextFromMCJson(
        text,
        source = sourcePath.name,
        path = filePath,
        pattern
    ).toList()
}
