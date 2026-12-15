package mct.gui.state

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mct.cli.cmd.project.AIConfig
import mct.cli.cmd.project.ProjectConfig
import mct.gui.model.*
import mct.gui.platform.ioDispatcher
import mct.gui.platform.revealInFileExplorer
import mct.gui.service.*
import mct.gui.services.*
import mct.gui.services.GuiBackend
import mct.gui.util.*

/** Project workflow state; commands run in process through `mct.gui.services`, so `mct project` is not re-implemented here. */
class ProjectController(
    private val backend: GuiBackend,
    private val scope: CoroutineScope,
    private val operations: OperationRunner,
    private val snackbar: SnackbarHostState,
) {
    /** Opened projects, most recent first, persisted to `~/.mct/projects.json`. */
    var history by mutableStateOf<List<ProjectHistoryEntry>>(emptyList())
        private set

    /** The open project; `null` means the overview page is showing. */
    var opened by mutableStateOf<ProjectHistoryEntry?>(null)
        private set

    var section by mutableStateOf(ProjectSection.Dashboard)
        private set

    var editor by mutableStateOf<ProjectConfigEditor?>(null)
        private set

    /** `mappings.json` and `terms.json`; `missing.json` is read-only, so it is just a list. */
    val mappings = ProjectTableEditor(ProjectTextFile.Mappings)
    val terms = ProjectTableEditor(ProjectTextFile.Terms)

    var missing by mutableStateOf<List<ProjectTextEntry>>(emptyList())
        private set

    var isDataLoading by mutableStateOf(false)
        private set

    var dataError by mutableStateOf<String?>(null)
        private set

    var runningAction by mutableStateOf<ProjectAction?>(null)
        private set

    /** A `mct project` run rewrites `mct.toml`, `mappings.json` and `terms.json` at the end, so pages disable edits meanwhile. */
    val isCommandRunning: Boolean
        get() = runningAction != null

    var initForm by mutableStateOf(ProjectInitForm())
        private set

    var isInitDialogVisible by mutableStateOf(false)
        private set

    var initError by mutableStateOf<String?>(null)
        private set

    /** Guards against an older load overwriting a newer one. */
    private var loadGeneration = 0L

    /** Guards [runningAction] against a cancelled run clearing its successor's state. */
    private var actionGeneration = 0L

    init {
        scope.launch { loadHistory() }
    }

    private suspend fun loadHistory() {
        val stored = withContext(ioDispatcher) { projectHistorySetting.load() }
        history = stored.entries.sortedByDescending { it.lastOpenedAt }
    }

    /** Serialises history writes and drops superseded snapshots, which would otherwise reorder the most recent project. */
    private val historyWrites = Mutex()
    private var historyGeneration = 0L
    private var historyWrittenGeneration = 0L

    private fun persistHistory() {
        val generation = ++historyGeneration
        val snapshot = ProjectHistory(history)
        scope.launch(ioDispatcher) {
            historyWrites.withLock {
                if (generation <= historyWrittenGeneration) return@withLock
                projectHistorySetting.save(snapshot)
                historyWrittenGeneration = generation
            }
        }
    }

    private fun record(entry: ProjectHistoryEntry) {
        history = listOf(entry) + history.filterNot { it.directory == entry.directory }
        persistHistory()
    }

    /** [knownConfig] avoids a second `mct.toml` read when the caller already has it. */
    fun open(entry: ProjectHistoryEntry, knownConfig: ProjectConfig? = null) {
        // A running command belongs to its project, so switching projects ends it rather than leaving its cancel button elsewhere.
        stopRunningAction()
        val target = entry.copy(lastOpenedAt = nowMillis())
        opened = target
        section = ProjectSection.Dashboard
        editor = ProjectConfigEditor(backend, target.directory)
        mappings.applyLoaded(emptyList())
        terms.applyLoaded(emptyList())
        missing = emptyList()
        dataError = null
        record(target)
        refreshData(knownConfig = knownConfig)
    }

    fun close() {
        stopRunningAction()
        // A load still in flight belongs to the closed project; the bump stops it landing its tables on the next one.
        ++loadGeneration
        opened = null
        section = ProjectSection.Dashboard
        editor = null
        mappings.applyLoaded(emptyList())
        terms.applyLoaded(emptyList())
        missing = emptyList()
        dataError = null
        isDataLoading = false
    }

    private fun stopRunningAction() {
        if (runningAction == null) return
        operations.cancel()
        runningAction = null
    }

    fun forget(entry: ProjectHistoryEntry) {
        history = history.filterNot { it.directory == entry.directory }
        persistHistory()
        if (opened?.directory == entry.directory) close()
    }

    /** Adopts an existing project; a directory without a readable `mct.toml` is rejected, not remembered. */
    fun importProject(directory: String) {
        scope.launch {
            val read = runCatching { backend.readProjectConfig(directory) }
            val config = read.getOrNull()
            if (config == null) {
                val reason = read.exceptionOrNull()?.message.orEmpty()
                snackbar.showSnackbar(
                    if (isRegularFile(joinPath(directory, PROJECT_FILE))) {
                        "无法导入：$PROJECT_FILE 解析失败（$reason）"
                    } else {
                        "无法导入：所选目录下没有 $PROJECT_FILE"
                    },
                )
                return@launch
            }
            val root = absolutePathOf(directory)
            val entry = ProjectHistoryEntry(
                name = config.name.ifBlank { fileNameOf(root) },
                directory = root,
            )
            open(entry, knownConfig = config)
            snackbar.showSnackbar("已导入项目「${entry.name}」")
        }
    }

    fun showSection(target: ProjectSection) {
        section = target
        // A failed load left the data pages empty; entering one retries instead of showing nothing.
        if (target != ProjectSection.Dashboard && dataError != null && !isDataLoading) refreshData()
    }

    /** One pass so pages agree, locating tables with [knownConfig] or a fresh read; [preserveEdits] keeps unsaved working copies. */
    fun refreshData(preserveEdits: Boolean = true, knownConfig: ProjectConfig? = null) {
        val target = opened ?: return
        val generation = ++loadGeneration
        isDataLoading = true
        scope.launch {
            val readConfig = runCatching { knownConfig ?: backend.readProjectConfig(target.directory) }
            val config = readConfig.getOrNull()
            if (generation != loadGeneration) return@launch
            if (config == null) {
                // Without the configuration the tables cannot even be located.
                val message = readConfig.exceptionOrNull()?.message ?: "无法读取 $PROJECT_FILE"
                editor?.failLoad(message)
                dataError = message
                isDataLoading = false
                return@launch
            }

            // The three tables are independent files; reading sequentially made a large mapping file delay the others.
            val readTables = runCatching {
                coroutineScope {
                    val mappingsJob = async {
                        backend.readProjectMappings(ProjectTextRequest(target.directory, config.mappings))
                            .map { ProjectTextEntry(it.source, it.target) }
                    }
                    val termsJob = async {
                        backend.readProjectTerms(ProjectTextRequest(target.directory, config.terms))
                            .map { ProjectTextEntry(it.source, it.target) }
                    }
                    val missingJob = async {
                        backend.readProjectMissing(target.directory)
                            .map { ProjectTextEntry(it.source, it.target) }
                    }
                    ProjectData(
                        config = config,
                        mappings = mappingsJob.await(),
                        mappingsPath = config.mappings,
                        terms = termsJob.await(),
                        termsPath = config.terms,
                        missing = missingJob.await(),
                    )
                }
            }
            if (generation != loadGeneration) return@launch

            // A table failure must not discard the config: it still replaces the editor, while the tables keep prior contents.
            val current = editor
            if (!preserveEdits || current?.isDirty != true) current?.applyLoaded(config)
            readTables.fold(
                onSuccess = { data ->
                    if (!preserveEdits || !mappings.isDirty) mappings.applyLoaded(data.mappings, data.mappingsPath)
                    if (!preserveEdits || !terms.isDirty) terms.applyLoaded(data.terms, data.termsPath)
                    missing = data.missing
                    dataError = null
                },
                onFailure = { error -> dataError = error.message ?: "读取项目文件失败" },
            )
            isDataLoading = false
        }
    }

    private data class ProjectData(
        val config: ProjectConfig,
        val mappings: List<ProjectTextEntry>,
        /** Path of each table as the configuration just read declares it. */
        val mappingsPath: String,
        val terms: List<ProjectTextEntry>,
        val termsPath: String,
        val missing: List<ProjectTextEntry>,
    )

    fun entriesOf(file: ProjectTextFile): List<ProjectTextEntry> = when (file) {
        ProjectTextFile.Mappings -> mappings.entries
        ProjectTextFile.Terms -> terms.entries
        ProjectTextFile.Missing -> missing
    }

    /** Editor of one text file, or `null` for the read-only `missing.json`. */
    fun editorOf(file: ProjectTextFile): ProjectTableEditor? = when (file) {
        ProjectTextFile.Mappings -> mappings
        ProjectTextFile.Terms -> terms
        ProjectTextFile.Missing -> null
    }

    /** The CLI refuses to run with a blank token or with the placeholder its default config carries. */
    private fun String.isAiTokenUnset(): Boolean = isBlank() || this == AIConfig.Default.token

    fun pathOf(file: ProjectTextFile): String = when (file) {
        ProjectTextFile.Mappings -> editor?.mappings?.value ?: file.defaultPath
        ProjectTextFile.Terms -> editor?.terms?.value ?: file.defaultPath
        ProjectTextFile.Missing -> PROJECT_MISSING_FILE
    }

    fun saveConfig() {
        val current = editor ?: return
        if (refuseWhileCommandRuns("保存项目配置")) return
        scope.launch {
            current.save().fold(
                onSuccess = {
                    snackbar.showSnackbar("项目配置已保存")
                    // Only the saved file is replaced; anything the user is still editing stays.
                    refreshData()
                },
                onFailure = { snackbar.showSnackbar(it.message ?: "项目配置保存失败") },
            )
        }
    }

    fun saveTable(file: ProjectTextFile) {
        val table = editorOf(file) ?: return
        if (refuseWhileCommandRuns("保存${file.title}")) return
        // Rows came from `loadedPath`, but the live path field may have been edited to a file the user never opened.
        val loadedFrom = table.loadedPath
        val configured = pathOf(file)
        if (loadedFrom != null && loadedFrom != configured) {
            scope.launch {
                snackbar.showSnackbar(
                    "「${file.title}」的路径已改为 $configured 但尚未保存配置；" +
                            "请先保存项目配置，再保存该表格",
                )
            }
            return
        }
        scope.launch {
            table.save { entries -> writeTable(file, entries) }.fold(
                onSuccess = { snackbar.showSnackbar("${file.title}已保存") },
                onFailure = { snackbar.showSnackbar(it.message ?: "${file.title}保存失败") },
            )
        }
    }

    /** The CLI rewrites the project files when the command ends, silently replacing any write accepted meanwhile. */
    private fun refuseWhileCommandRuns(what: String): Boolean {
        val running = runningAction ?: return false
        scope.launch {
            snackbar.showSnackbar("「${running.label}」正在运行，结束后才能$what")
        }
        return true
    }

    private suspend fun writeTable(file: ProjectTextFile, entries: List<ProjectTextEntry>) {
        // Throw rather than return quietly: a save that wrote nothing must not be reported as saved.
        val directory = requireNotNull(opened) { "项目已关闭" }.directory
        val config = requireNotNull(editor) { "项目已关闭" }
        val pretty = config.prettyJson.value
        when (file) {
            ProjectTextFile.Mappings -> backend.writeProjectMappings(
                ProjectWriteRequest(
                    directory, config.mappings.value,
                    entries.map { TextEntry(it.source, it.target) }, pretty,
                ),
            )

            ProjectTextFile.Terms -> backend.writeProjectTerms(
                ProjectWriteRequest(
                    directory, config.terms.value,
                    entries.map { TextEntry(it.source, it.target) }, pretty,
                ),
            )

            ProjectTextFile.Missing -> Unit
        }
    }

    /** Writes every edited file before a command runs, so the CLI acts on what is on screen; false if any write failed. */
    private suspend fun flushEditors(): Boolean {
        var ok = true
        editor?.takeIf { it.isDirty }?.save()?.onFailure {
            ok = false
            snackbar.showSnackbar(it.message ?: "项目配置保存失败")
        }
        for (table in listOf(mappings, terms)) {
            if (!table.isDirty) continue
            table.save { entries -> writeTable(table.file, entries) }.onFailure {
                ok = false
                snackbar.showSnackbar(it.message ?: "${table.file.title}保存失败")
            }
        }
        return ok
    }

    /** Runs one subcommand then reloads: every command can rewrite mappings and `update` rewrites the missing pool. */
    fun run(action: ProjectAction) {
        val directory = opened?.directory ?: return
        preflight(action)?.let { problem ->
            scope.launch { snackbar.showSnackbar(problem) }
            return
        }
        val generation = ++actionGeneration
        runningAction = action
        operations.launch {
            try {
                if (action == ProjectAction.Download && withContext(ioDispatcher) {
                        mct.gui.platform.checkPathExists(joinPath(directory, "src"))
                    }) {
                    snackbar.showSnackbar("项目里已经有 src/，请先备份并移除该目录")
                    return@launch
                }
                if (!flushEditors()) {
                    snackbar.showSnackbar("有文件未能保存，已取消「${action.label}」")
                    return@launch
                }
                backend.runProjectAction(ProjectActionRequest(directory, action.name.lowercase()))
            } finally {
                if (generation == actionGeneration) runningAction = null
                refreshData()
            }
        }
    }

    fun cancel() = operations.cancel()

    /** First reason [action] cannot run, or `null`; the CLI reports most failures by printing and returning normally. */
    fun preflight(action: ProjectAction): String? {
        val directory = opened?.directory ?: return null
        val config = editor ?: return null
        val extracted = cachedExtractions(directory).isNotEmpty()
        return when {
            // `project download` fetches `map_info.source` and must create `src/` itself.
            action == ProjectAction.Download -> when {
                config.mapInfo.value.source.isNullOrBlank() ->
                    "未设置地图来源：请在项目配置的地图信息中填写 source"

                else -> null
            }

            // `project preprocessing` reads `src/` and nothing else, so it needs no extraction cache.
            action == ProjectAction.Preprocessing ->
                if (isRegularFile(joinPath(joinPath(directory, "src"), "level.dat"))) {
                    null
                } else {
                    "项目里没有 src/level.dat：请重新用源存档初始化项目"
                }

            action != ProjectAction.Update && action != ProjectAction.Download && !extracted ->
                "还没有提取结果：请先运行「更新」"

            action == ProjectAction.Build || action == ProjectAction.Patch ->
                if (mappings.entries.isEmpty()) "还没有映射：请先运行「翻译」或手动添加" else null

            // `project term` reads `missing.json` itself, while `project translate` uses the cache, so an empty pool must not block the latter.
            action == ProjectAction.Term && missing.isEmpty() ->
                "没有待翻译的文本：映射已经覆盖了全部提取结果，或先运行「更新」"

            action == ProjectAction.Term || action == ProjectAction.Translate ->
                if (config.engineKind.value == ProjectEngineKind.Ai && config.aiToken.value.isAiTokenUnset()) {
                    "AI 未配置：请在项目配置里填写 ai.token，或把翻译引擎改为 API"
                } else {
                    null
                }

            else -> null
        }
    }

    /** Extraction caches the CLI writes; without one, its commands abort immediately. */
    private fun cachedExtractions(directory: String): List<String> =
        listJsonFiles(joinPath(directory, "cache"))

    fun showInitDialog() {
        initError = null
        isInitDialogVisible = true
    }

    fun hideInitDialog() {
        initError = null
        isInitDialogVisible = false
    }

    fun updateInitForm(transform: (ProjectInitForm) -> ProjectInitForm) {
        initForm = transform(initForm)
    }

    fun initialise() {
        val form = initForm
        val error = when {
            form.directory.isBlank() -> "请选择项目工作目录"
            else -> projectNameError(form.name)
                ?: if (form.source.isBlank()) "请选择源存档目录" else null
        }
        if (error != null) {
            initError = error
            return
        }
        initError = null
        operations.launch {
            val root = try {
                backend.initProject(ProjectInitRequest(form.directory, form.name, form.source, form.engine.key))
            } catch (failure: Exception) {
                if (failure !is kotlinx.coroutines.CancellationException) initError = failure.message ?: "创建项目失败"
                throw failure
            }
            isInitDialogVisible = false
            // Keep the working directory: creating a second project next to the first is common.
            initForm = ProjectInitForm(directory = form.directory)
            open(ProjectHistoryEntry(name = form.name.trim(), directory = root))
        }
    }

    /** Missing paths open an unrelated folder, so the closest existing ancestor is revealed with a note naming it. */
    fun revealPath(path: String) {
        if (path.isBlank()) return
        val target = absolutePathOf(path)
        val existing = existingAncestorOrNull(path)
        when {
            existing == null -> scope.launch { snackbar.showSnackbar("无法在资源管理器中打开: $path") }
            existing != target -> {
                reveal(existing)
                scope.launch { snackbar.showSnackbar("${fileNameOf(target)} 还不存在，已打开 ${fileNameOf(existing)}") }
            }

            else -> reveal(existing)
        }
    }

    private fun reveal(path: String) {
        if (!revealInFileExplorer(path)) {
            scope.launch { snackbar.showSnackbar("无法在资源管理器中打开: $path") }
        }
    }

    /** Reveal a path of the open project, resolving project-relative paths like the CLI does. */
    fun revealProjectFile(path: String) {
        val directory = opened?.directory ?: return
        if (path.isBlank()) return
        revealPath(resolveProjectPath(directory, path))
    }
}
