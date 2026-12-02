package mct.gui.services

import mct.Env
import mct.gui.model.ConvertFormat
import mct.gui.model.ConvertToolState

// Converts via the CLI's `ConvertCommand`, so format detection, IR decoding and NBT compression are not re-implemented.
// Options left at `auto` are omitted so the CLI default applies; compression is always spelled out so the console is a complete record.
context(env: Env)
suspend fun convertFormats(state: ConvertToolState) {
    val arguments = buildList {
        add("kit")
        add("convert")
        add("--input")
        add(state.input)
        if (state.batch) {
            // Batch mode writes `<stem>.<format>` under this directory; omitting `--output` would default to the CLI's working directory (install dir on desktop, `/` on Android).
            add("--regex")
            add("--input-dir")
            add(state.currentDirectory)
            add("--output")
            add(state.output)
        } else {
            add("--output")
            add(state.output)
        }
        if (state.inputFormat != ConvertFormat.Auto) {
            add("--input-format")
            add(state.inputFormat.key)
        }
        if (state.outputFormat != ConvertFormat.Auto) {
            add("--output-format")
            add(state.outputFormat.key)
        }
        add("--compression")
        add(state.compression.key)
        // Blank means "the CLI's default level", which is not a value the flag can express.
        state.compressionLevel.toIntOrNull()?.let {
            add("--compression-level")
            add(it.toString())
        }
        if (state.pretty) add("--pretty")
    }
    runCliCommand(arguments)
    env.logger.info {
        if (state.batch) {
            "已转换 ${state.currentDirectory} 下匹配「${state.input}」的文件"
        } else {
            "已转换: ${state.input} -> ${state.output}"
        }
    }
}
