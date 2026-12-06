package mct.dp.mcfunction

import mct.MCTPattern
import mct.command.extractTextFromCommands
import mct.dp.DatapackExtractorForText
import mct.model.patch.DatapackExtraction.MCFunction
import mct.model.patch.DatapackReplacement
import mct.util.patch


internal fun MCFunctionExtractor(
    patterns: MCTPattern,
) = DatapackExtractorForText("MCFunction", "mcfunction") { _, _, text ->
    extractTextFromCommands(
        commandStr = text, patterns = patterns
    ).map { extracted ->
        MCFunction(extracted.indices, extracted.content, extracted.syntax, extracted.format)
    }.toList()
}


internal fun String.backfillMCFunction(replacements: List<DatapackReplacement.MCFunction>): String = patch(replacements)
