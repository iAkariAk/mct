package mct.dp.nbt

import arrow.core.raise.context.raise
import kotlinx.serialization.SerializationException
import mct.MCTPattern
import mct.dp.DatapackExtractorForSource
import mct.dp.NbtExtractError
import mct.model.patch.DatapackExtraction
import mct.nbt.extractText
import mct.serializer.NbtGzip
import net.benwoodworth.knbt.NbtTag
import net.benwoodworth.knbt.decodeFromSource

internal fun NbtExtractor(pattern: MCTPattern) = DatapackExtractorForSource("Nbt", "nbt") { sourcePath, filePath, source ->
    try {
        val nbt = NbtGzip.decodeFromSource<NbtTag>(source)
        nbt.extractText(pattern).map {
            DatapackExtraction.Nbt(it)
        }.toList()
    } catch (e: SerializationException) {
        raise(NbtExtractError.NbtDecodeError(sourcePath.name, filePath, e))
    }
}
