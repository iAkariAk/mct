package mct.worker

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.json.okio.encodeToBufferedSink
import mct.Env
import mct.gui.service.ConvertRequest
import mct.gui.service.core.writeAtomically
import mct.serializer.MCTJson
import mct.serializer.NbtCommon
import mct.serializer.Snbt
import mct.util.Regex2
import mct.util.formatir.IRElement
import net.benwoodworth.knbt.*
import okio.Path
import okio.Path.Companion.toPath

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal fun convert(env: Env, request: ConvertRequest) = with(request) {
    val fs = env.fs
    val nbt = Nbt(NbtCommon) {
        compression = when (request.compression) {
            "gzip" -> NbtCompression.Gzip
            "zlib" -> NbtCompression.Zlib
            "none" -> NbtCompression.None
            else -> error("未知压缩方式")
        }
        compressionLevel = request.compressionLevel?.also { require(it in 1..9) }
    }
    val snbt = StringifiedNbt(Snbt) { prettyPrint = pretty }
    val json = Json(MCTJson) { prettyPrint = pretty }
    fun format(name: String, file: Path): String =
        when (val key = if (name == "auto") file.name.substringAfterLast('.').lowercase() else name) {
            "dat" -> "nbt"
            "json", "snbt", "nbt" -> key
            else -> error("未知格式 $key")
        }

    fun convertFile(source: Path, target: Path) {
        val ir: IRElement = fs.read(source) {
            when (format(inputFormat, source)) {
                "json" -> json.decodeFromBufferedSource<IRElement>(this)
                "snbt" -> snbt.decodeFromString<IRElement>(readUtf8())
                else -> nbt.decodeFromSource<IRElement>(this)
            }
        }
        writeAtomically(fs, target) { temp ->
            fs.write(temp) {
                when (format(outputFormat, target)) {
                    "json" -> json.encodeToBufferedSink(ir, this)
                    "snbt" -> writeUtf8(snbt.encodeToString(ir))
                    else -> nbt.encodeToSink(ir, this)
                }
            }
        }
        env.logger.info { "已转换 $source → $target" }
    }

    val target = output.toPath()
    if (batch) {
        require(outputFormat in listOf("json", "nbt", "snbt")) { "批量转换需要指定输出格式" }
        val pattern = Regex2(input)
        val files = fs.listRecursively(currentDirectory.toPath()).filter {
            fs.metadata(it).isRegularFile && pattern.matches(it.toString())
        }.toList()
        require(files.isNotEmpty()) { "未找到匹配的文件" }
        val outputs = files.map { target / (it.name.substringBeforeLast('.') + "." + outputFormat) }
        require(outputs.distinct().size == files.size) { "批量转换存在同名输出文件" }
        files.zip(outputs).forEach { (from, to) -> convertFile(from, to) }
    } else convertFile(input.toPath(), target)
}
