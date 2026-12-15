package mct.cli

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual fun createLogDispatcher(): CoroutineDispatcher = Dispatchers.Default
