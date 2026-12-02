package mct.gui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mct.gui.model.ProjectTextEntry
import mct.gui.model.ProjectTextFile

/** Working copy of one project table; file order is preserved because the CLI writes it that way. */
class ProjectTableEditor(val file: ProjectTextFile) {
    var entries by mutableStateOf<List<ProjectTextEntry>>(emptyList())
        private set

    var isDirty by mutableStateOf(false)
        private set

    var isSaving by mutableStateOf(false)
        private set

    /** Rows were loaded from this path; the controller refuses to save them to a different configured path. */
    var loadedPath by mutableStateOf<String?>(null)
        private set

    /** Serialises saves so two of them cannot write the same file at once. */
    private val saveLock = Mutex()

    fun applyLoaded(loaded: List<ProjectTextEntry>, path: String? = null) {
        entries = loaded
        loadedPath = path
        isDirty = false
    }

    /** The source text is the key, so a duplicate is rejected instead of overwriting a translation. */
    fun add(source: String, target: String?) {
        val key = normalizeSource(source)
        require(entries.none { it.source == key }) { "「$key」已存在" }
        entries = entries + ProjectTextEntry(key, target.orNull())
        isDirty = true
    }

    /** [previousSource] is the key before the edit, so renaming onto another entry is rejected. */
    fun update(previousSource: String, source: String, target: String?) {
        val key = normalizeSource(source)
        require(entries.none { it.source == key && it.source != previousSource }) { "「$key」已存在" }
        val index = entries.indexOfFirst { it.source == previousSource }
        val updated = ProjectTextEntry(key, target.orNull())
        entries = if (index < 0) entries + updated else entries.toMutableList().also { it[index] = updated }
        isDirty = true
    }

    fun remove(source: String) {
        entries = entries.filterNot { it.source == source }
        isDirty = true
    }

    /** Snapshots rows after the lock, and clears [isDirty] only if no edit landed during the write. */
    suspend fun save(write: suspend (List<ProjectTextEntry>) -> Unit): Result<Unit> = saveLock.withLock {
        val snapshot = entries
        isSaving = true
        runCatching { write(snapshot) }
            .onSuccess { if (entries == snapshot) isDirty = false }
            .also { isSaving = false }
    }

    private fun normalizeSource(source: String): String {
        val trimmed = source.trim()
        require(trimmed.isNotEmpty()) { "原文不能为空" }
        return trimmed
    }
}

/** The terms table always stores a translation; mapping entries use `null` for "not translated yet". */
private fun String?.orNull(): String? = this?.takeIf { it.isNotEmpty() }
