package mct.gui.service

import kotlinx.serialization.StringFormat
import kotlinx.serialization.decodeFromString
import mct.cli.cmd.project.ProjectConfig
import mct.cli.util.literal

fun StringFormat.decodeProjectConfig(text: String): ProjectConfig =
    decodeFromString<ProjectConfig>(text).withLiteralCredentials()

fun ProjectConfig.withLiteralCredentials() = copy(
    ai = ai.copy(
        envApiUrl = lazyOf(ai.envApiUrl.literal()),
        envToken = lazyOf(ai.envToken.literal()),
        envModel = lazyOf(ai.envModel.literal()),
    )
)
