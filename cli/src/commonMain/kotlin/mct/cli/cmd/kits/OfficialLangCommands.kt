package mct.cli.cmd.kits

import arrow.core.raise.Raise
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.int
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.MCTError
import mct.cli.BaseCommand
import mct.cli.path
import mct.extra.download.downloadOfficialLang
import mct.util.io.readJson
import mct.util.io.writeJson

class OfficialLangCommands : BaseCommand("official", "Download official lang files") {
    init {
        subcommands(DownloadLangCommand(), CombineTermTableCommand())
    }

    private class DownloadLangCommand : BaseCommand("download", "Download all lang files") {
        val mcVersion by option("--mcversion", "-mv").default("latest")
        val output by option("--output", "-o").path().required()
        val concurrency by option("--concurrency", "-C").int().default(20)

        context(_: Raise<MCTError>)
        override suspend fun App() {
            downloadOfficialLang(mcVersion, output, concurrency)
        }
    }

    private class CombineTermTableCommand : BaseCommand("combine", "Combine two lang file to MCT term table") {
        val from by option("--from", "-f").path().required()
        val to by option("--to", "-t").path().required()
        val output by option("--output", "-o").path().required()

        context(_: Raise<MCTError>)
        override suspend fun App() {
            val lang1 = from.readJson<JsonObject>()
            val lang2 = to.readJson<JsonObject>()
            val terms = lang2.mapKeys { [key, _] -> lang1[key]?.jsonPrimitive?.content ?: key }.let(::JsonObject)
            output.writeJson(terms)

        }
    }
}



