package mct.gui.service.core

import kotlinx.serialization.encodeToString
import mct.Env
import mct.cli.cmd.project.MCTToml
import mct.cli.cmd.project.ProjectConfig
import mct.gui.service.decodeProjectConfig
import okio.Path

fun readProjectConfigFile(env: Env, root: Path): ProjectConfig {
    val path = root / "mct.toml"
    check(env.fs.exists(path)) { "不是项目目录（未找到 mct.toml）：$root" }
    env.logger.info { "读取项目配置: $path" }
    return MCTToml.decodeProjectConfig(env.fs.read(path) { readUtf8() })
}

fun writeProjectConfigFile(env: Env, root: Path, config: ProjectConfig) {
    val path = root / "mct.toml"
    // ktoml adds a newline to @TomlMultiline on every round trip.
    val ai = config.ai.copy(literatureStyle = config.ai.literatureStyle.removeSuffix("\n"))
    val text = MCTToml.encodeToString(config.copy(ai = ai))
    writeAtomically(env.fs, path) { temp -> env.fs.write(temp) { writeUtf8(text) } }
    env.logger.info { "已写入项目配置: $path" }
}
