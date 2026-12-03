package mct.gui.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okio.FileSystem

/** Seams shared by both JVM targets; `desktopMain`/`androidMain` add only the differing declarations. */

actual val platformFileSystem: FileSystem get() = FileSystem.SYSTEM
actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO

