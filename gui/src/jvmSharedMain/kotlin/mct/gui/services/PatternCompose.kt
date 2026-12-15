package mct.gui.services

import mct.EnvHolder
import mct.MCTPattern
import mct.gui.model.MCTPatternState

context(_: EnvHolder)
fun composePattern(patterns: MCTPatternState): MCTPattern =
    mct.gui.service.core.composePattern(patterns.snapshot())
