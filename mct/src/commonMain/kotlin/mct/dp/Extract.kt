package mct.dp

import arrow.core.getOrElse
import arrow.core.raise.Raise
import arrow.core.raise.context.either
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import mct.*
import mct.command.BuiltinCommandPatterns
import mct.command.CommandExtractPattern
import mct.command.ExtractPatternSet
import mct.command.plus
import mct.dp.mcfunction.MCFunctionExtractor
import mct.dp.mcjson.MCJsonExtractor
import mct.dp.nbt.NbtExtractor
import mct.model.patch.DatapackExtraction
import mct.model.patch.DatapackExtractionGroup
import mct.util.IO
import mct.util.io.*
import okio.BufferedSource
import okio.Path

fun List<CommandExtractPattern>.compile(hasBuiltin: Boolean = true) =
    compileWith(if (hasBuiltin) BuiltinCommandPatterns else null)

fun List<CommandExtractPattern>.compileWith(inheritance: ExtractPatternSet? = null): ExtractPatternSet {
    val new = groupBy { it.command }.toMap()
    return if (inheritance != null) inheritance + new else new
}

fun MCTWorkspace.extractFromDatapack(
    pattern: MCTPattern = MCTPattern.Default,
): Flow<DatapackExtractionGroup> {
    if (pattern.mcjson == null) logger.warning { "The filter was disabled, which causes export all string out of mcjson from the datapack" }
    logger.info { "Scanning datapacks in $datapackDir" }

    val extractors = ExtractorSet.from(pattern)
    if (!fs.exists(datapackDir)) {
        logger.error { "Datapacks directory doesn't exist" }
        return emptyFlow()
    }

    return fs.list(datapackDir).asFlow()
        .flatMapMerge(config.parallelism) {
            extractDatapack(it, extractors) ?: emptyFlow()
        }.flowOn(Dispatchers.IO)
}

context(_: EnvHolder)
internal fun extractDatapack(
    path: Path,
    extractors: ExtractorSet,
): Flow<DatapackExtractionGroup>? {
    val metadata = fs.metadata(path)
    val walk = if (metadata.isDirectory) {
        fs.walkDirectory(path)
    } else if (path.endsWith(".zip")) {
        fs.walkZip(path)
    } else null
    if (walk == null) return null

    return flow {
        // The lifecycle of `use` should be contained within `flow`
        walk.read { "__MACOSX" !in it.path.segments && it.size != 0L }.use { reading ->
            reading.mapNotNull { reading ->
                reading to (extractors[reading.file.path.extension] ?: return@mapNotNull null)
            }
                .flatMap { [reading, extractor] ->
                    either {
                        logger.debug {
                            "Extracting ${reading.file.path} via $extractor"
                        }
                        sequenceOf(extractor.extractAsGroup(path, reading))
                    }.getOrElse { error ->
                        logger.error { error.message }
                        emptySequence()
                    }
                }
                .filter { it.extractions.isNotEmpty() }
                .forEach { emit(it) }
        }
    }
}

context(_: Raise<ExtractError>, _: EnvHolder)
private fun Extractor.extractAsGroup(
    sourcePath: Path,
    reading: StreamingFileReading,
): DatapackExtractionGroup {
    val extractions = extract(sourcePath, reading).toList()
    logger.debug { "Extracted ${extractions.size} texts from ${reading.file.path}" }
    return DatapackExtractionGroup(
        source = sourcePath.name,
        path = reading.file.path.unixString(),
        extractions
    )
}
internal typealias ExtractorSet = DatapackExtractorSet
internal typealias Extractor = DatapackExtractor

fun interface DatapackExtractorSet {
    operator fun get(extension: String): Extractor?

    companion {
        fun from(pattern: MCTPattern): DatapackExtractorSet {
            val map = buildMap {
                fun add(constructExtractor: (pattern: MCTPattern) -> Extractor) {
                    val extractor = constructExtractor(pattern)
                    put(extractor.targetExtension, extractor)
                }
                add(::MCFunctionExtractor)
                add(::MCJsonExtractor)
                add(::NbtExtractor)
            }
            return DatapackExtractorSet(map::get)
        }
    }
}

interface DatapackExtractor {
    val targetExtension: String

    context(_: Raise<ExtractError>, _: EnvHolder)
    fun extract(
        sourcePath: Path,
        reading: StreamingFileReading,
    ): List<DatapackExtraction>
}

fun DatapackExtractor(
    name: String,
    targetExtension: String,
    extract: context(Raise<ExtractError>, EnvHolder) (
        sourcePath: Path,
        reading: StreamingFileReading,
    ) -> List<DatapackExtraction>,
) = object : Extractor {
    override val targetExtension = targetExtension

    context(_: Raise<ExtractError>, _: EnvHolder)
    override fun extract(
        sourcePath: Path,
        reading: StreamingFileReading,
    ): List<DatapackExtraction> = extract(sourcePath, reading)

    override fun toString() = "Extractor($name)"
}

@Suppress("FunctionName")
fun DatapackExtractorForSource(
    name: String,
    targetExtension: String,
    extract: context(Raise<ExtractError>, EnvHolder) (
        sourcePath: Path,
        filePath: Path,
        source: BufferedSource,
    ) -> List<DatapackExtraction>,
) = DatapackExtractor(name, targetExtension) { sourcePath, (file, tmp) ->
    val [getSource, close] = tmp
    val source = getSource()
    try {
        extract(sourcePath, file.path, source)
    } finally {
        close(source)
    }
}

@Suppress("FunctionName")
fun DatapackExtractorForText(
    name: String,
    targetExtension: String,
    extract: context(Raise<ExtractError>, EnvHolder) (
        sourcePath: Path,
        filePath: Path,
        text: String,
    ) -> List<DatapackExtraction>,
) = DatapackExtractorForSource(name, targetExtension) { sourcePath, filePath, source ->
    val text = source.readUtf8()
    extract(sourcePath, filePath, text)
}

