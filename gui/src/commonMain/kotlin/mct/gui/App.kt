package mct.gui

import androidx.compose.animation.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mct.gui.components.AppShell
import mct.gui.components.FunctionSurface
import mct.gui.components.LogConsole
import mct.gui.model.*
import mct.gui.pages.*
import mct.gui.platform.revealInFileExplorer
import mct.gui.platform.shellBottomInsetPadding
import mct.gui.service.*
import mct.gui.services.snapshot
import mct.gui.services.toBackendRequest
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun App(vm: AppViewModel, modifier: Modifier = Modifier) {
    // Padding must sit inside the shell: its navigation area is part of it, so the bottom inset applies within.
    val rootModifier = remember { Modifier.fillMaxSize().padding(16.dp) }

    DisposableEffect(Unit) { onDispose { vm.dispose() } }

    LaunchedEffect(Unit) { vm.settings.load() }

    // Reading `state` fields directly would subscribe this composable to all of TranslateState; derive to narrow it.
    val apiUrl by remember { derivedStateOf { vm.translation.state.apiUrl } }
    val apiToken by remember { derivedStateOf { vm.translation.state.apiToken } }
    val model by remember { derivedStateOf { vm.translation.state.model } }

    LaunchedEffect(apiUrl, apiToken) {
        // Avoid opening a client and listing models for every keystroke.
        delay(500.milliseconds)
        vm.translation.setupApiClient()
    }

    LaunchedEffect(model, GuiSettings.useStreamApi, GuiSettings.temperature) {
        vm.translation.setupChatCompletion()
    }

    LaunchedEffect(Unit) { vm.settings.autoSave() }

    // Stable identity: the console memoises each rendered line on these callbacks.
    val showReasoning: () -> Unit = remember(vm) { { vm.reasoning.visible = true } }
    val openPath: (String) -> Unit = remember(vm) {
        { path ->
            if (!revealInFileExplorer(path)) {
                vm.scope.launch { vm.snackbarHostState.showSnackbar("无法在资源管理器中打开: $path") }
            }
        }
    }

    Box(modifier = modifier.then(rootModifier)) {
        // The shell already lays out page and console, so it is the tree's only split pane; wrapping it again would show the page twice.
        Box(Modifier.padding(shellBottomInsetPadding())) {
            AppShell(
                selectedTab = vm.selectedTab,
                onTabSelected = { tab ->
                    if (tab != vm.selectedTab) vm.selectedTab = tab
                },
                consoleVisible = vm.consoleVisible,
                consolePanel = { consoleModifier ->
                    LogConsole(
                        logs = vm.logs,
                        onShowReasoning = showReasoning,
                        onOpenPath = openPath,
                        modifier = consoleModifier,
                    )
                },
            ) { contentModifier ->
                Box(contentModifier) {
                    CompositionLocalProvider(mct.gui.components.LocalPatternBackend provides vm.backend) {
                        AppContent(vm)
                    }
                    SnackbarHost(
                        hostState = vm.snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        // The overlays sit above the shell so they cover the navigation suite as well.
        SettingsSheet(
            visible = vm.settingsVisible,
            onDismiss = { vm.settingsVisible = false },
        )
        if (vm.reasoning.visible) {
            val activeReasoningIds by remember {
                derivedStateOf { vm.reasoning.active.filterValues { it }.keys.toSet() }
            }
            ReasoningSheet(
                reasoningContents = vm.reasoning.contents,
                activeReasoningIds = activeReasoningIds,
                onClear = { vm.reasoning.clear() },
                onDismiss = { vm.reasoning.visible = false },
            )
        }
    }
}

@Composable
private fun AppContent(vm: AppViewModel) {
    val tabScrollStates = remember {
        Tab.entries.filterNot { it == Tab.Project || it == Tab.Toolbox }.associateWith { ScrollState(initial = 0) }
    }
    val pageTravelPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    val paneModifier = remember { Modifier.fillMaxSize() }
    val setExtractState: (ExtractState) -> Unit = remember(vm) { { vm.extractState = it } }
    val setTranslateState: (TranslateState) -> Unit = remember(vm) { { vm.translation.state = it } }
    val setTermExtractState: (TermExtractState) -> Unit = remember(vm) { { vm.termExtractState = it } }
    val setBackfillState: (BackfillState) -> Unit = remember(vm) { { vm.backfillState = it } }
    val setPatchState: (PatchState) -> Unit = remember(vm) { { vm.patchState = it } }
    val setToolboxState: (ToolboxState) -> Unit = remember(vm) { { vm.toolboxState = it } }

    val motionScheme = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = vm.selectedTab,
        modifier = paneModifier,
        transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            val enter = slideInHorizontally(
                animationSpec = motionScheme.defaultSpatialSpec(),
                initialOffsetX = { _ -> dir * pageTravelPx },
            ) + fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
            val exit = slideOutHorizontally(
                animationSpec = motionScheme.fastSpatialSpec(),
                targetOffsetX = { _ -> -dir * pageTravelPx },
            ) + fadeOut(animationSpec = motionScheme.fastEffectsSpec())
            enter togetherWith exit
        },
        label = "tab-content",
    ) { tab ->
        // Project and toolbox own their function area and scrolling, so they bypass the shared surface and scroll column.
        when (tab) {
            Tab.Project -> {
                ProjectNavigationHost(
                    controller = vm.project,
                    isRunning = vm.operations.isRunning,
                )
            }

            Tab.Toolbox -> {
                ToolboxPanel(
                    state = vm.toolboxState,
                    onStateChange = setToolboxState,
                    isRunning = vm.operations.isRunning,
                    onRunOperation = { operation ->
                        vm.operations.launch {
                            val state = vm.toolboxState
                            run {
                                when (operation) {
                                    ToolboxOperation.PointerTest -> {
                                        val result = vm.backend.pointerTest(
                                            PointerTestRequest(
                                                kind = state.pointerKind.key,
                                                patternPath = state.pointerPatternPath.takeIf { it.isNotBlank() },
                                                noBuiltin = state.noBuiltin,
                                                pointer = state.pointerInput,
                                            ),
                                        )
                                        // Read state at write time: the panel stays usable during the run, so writing back the pre-run snapshot would revert edits.
                                        vm.toolboxState = vm.toolboxState.copy(pointerResult = result.toString())
                                    }

                                    ToolboxOperation.PatternInspect -> {
                                        val preview = vm.backend.inspectPattern(
                                            PatternInspectRequest(state.patternPatterns.snapshot()),
                                        )
                                        val current = vm.toolboxState
                                        if (current.patternPatterns == state.patternPatterns && current.patternMode == state.patternMode) {
                                            vm.toolboxState = current.copy(patternResult = preview)
                                        }
                                    }

                                    // Preview derives its content from the field, so its branch is intentionally a no-op.
                                    ToolboxOperation.ComponentPreview -> Unit

                                    ToolboxOperation.Convert -> vm.backend.convert(
                                        ConvertRequest(
                                            input = state.convert.input,
                                            output = state.convert.output,
                                            inputFormat = state.convert.inputFormat.key,
                                            outputFormat = state.convert.outputFormat.key,
                                            compression = state.convert.compression.key,
                                            compressionLevel = state.convert.compressionLevel.toIntOrNull(),
                                            pretty = state.convert.pretty,
                                            batch = state.convert.batch,
                                            currentDirectory = state.convert.currentDirectory,
                                        ),
                                    )
                                    // Only the load goes through this dispatch; the page's export/overwrite buttons act on the held map, not a one-shot form.
                                    ToolboxOperation.MapFile -> vm.mapTool.load(state.map.input)
                                    ToolboxOperation.ExportSnbt -> vm.backend.exportSnbt(
                                        ExportSnbtRequest(state.exportInput, state.exportOutput),
                                    )

                                    ToolboxOperation.FlattenPool -> vm.backend.flattenPool(
                                        FlattenPoolRequest(
                                            state.poolInput, state.poolOutput, state.poolKind.key, state.poolSimply,
                                        ),
                                    )

                                    ToolboxOperation.UnflattenPool -> vm.backend.unflattenPool(
                                        UnflattenPoolRequest(
                                            state.poolInput,
                                            state.mappingInput,
                                            state.poolOutput,
                                            state.dataVersion.toIntOrNull(),
                                        ),
                                    )

                                    ToolboxOperation.GenerateMtlx -> vm.backend.generateMtlx(
                                        GenerateMtlxRequest(state.poolInput, state.poolOutput, state.mtlxSource.name),
                                    )

                                    ToolboxOperation.TranslateMtlx -> vm.backend.translateMtlx(
                                        TranslateMtlxRequest(state.mtlxInput, state.poolInput, state.poolOutput),
                                    )

                                    ToolboxOperation.ReplaceAll -> vm.backend.replaceAll(
                                        ReplaceAllRequest(
                                            state.poolInput,
                                            state.poolOutput,
                                            state.replacement,
                                            state.dataVersion.toIntOrNull(),
                                        ),
                                    )

                                    ToolboxOperation.ExportSchema -> vm.backend.exportSchema(
                                        ExportSchemaRequest(state.schemaKind.key, state.poolOutput),
                                    )

                                    ToolboxOperation.CommandTest -> {
                                        val result = vm.backend.testCommandPatterns(
                                            CommandTestRequest(state.commandInput, state.commandPatterns.snapshot()),
                                        )
                                        vm.toolboxState = vm.toolboxState.copy(commandResult = result)
                                    }

                                    ToolboxOperation.DownloadOfficialLanguage -> runCatching {
                                        vm.backend.downloadOfficialLanguages(
                                            OfficialLangRequest(
                                                version = state.officialMinecraftVersion,
                                                output = state.officialOutput,
                                                concurrency = state.officialConcurrency.toInt(),
                                            ),
                                        )
                                    }.onFailure { vm.scope.launch { vm.snackbarHostState.showSnackbar(it.message.orEmpty()) } }

                                    ToolboxOperation.CombineOfficialLanguage -> vm.backend.combineOfficialLanguages(
                                        CombineLangRequest(
                                            state.officialSourceLanguage,
                                            state.officialTargetLanguage,
                                            state.poolOutput,
                                        ),
                                    )
                                }
                            }
                        }
                    },
                    onCancelOperation = vm.operations::cancel,
                    mapController = vm.mapTool,
                )
            }

            else -> {
                FunctionSurface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize()
                            .verticalScroll(tabScrollStates.getValue(tab)),
                    ) {
                        when (tab) {
                            Tab.Extract -> ExtractPanel(
                                state = vm.extractState,
                                onStateChange = setExtractState,
                                isRunning = vm.operations.isRunning,
                                onRun = {
                                    vm.operations.launch {
                                        vm.backend.extract(vm.extractState.toBackendRequest())
                                    }
                                })

                            Tab.Translate -> TranslatePanel(
                                state = vm.translation.state,
                                onStateChange = setTranslateState,
                                translationProgress = { vm.translation.progress },
                                translationStatus = { vm.translation.status },
                                isRunning = vm.operations.isTranslating,
                                onRun = {
                                    vm.translation.resetProgress()
                                    vm.reasoning.clear()
                                    vm.operations.launch(isTranslation = true) {
                                        val request = vm.translation.state.toBackendRequest()
                                        runCatching { vm.backend.translate(request) }
                                            .onFailure {
                                                if (it is kotlinx.coroutines.CancellationException) throw it
                                                vm.logs.add(
                                                    LogEntry(
                                                        null,
                                                        "翻译被取消，已保存已完成的翻译" +
                                                            if (request.output.isNotBlank()) "" else "",
                                                    ),
                                                )
                                                vm.scope.launch { vm.snackbarHostState.showSnackbar(it.message.orEmpty()) }
                                            }
                                    }
                                },
                                onCancel = { vm.operations.cancel() },
                                onOptimizePrompt = { vm.translation.optimizeLiteratureStyle() })

                            Tab.TermExtract -> TermExtractPanel(
                                state = vm.termExtractState,
                                onStateChange = setTermExtractState,
                                isRunning = vm.operations.isRunning,
                                onRun = {
                                    vm.reasoning.clear()
                                    vm.operations.launch {
                                        runCatching { vm.backend.extractTerms(vm.termExtractState.toBackendRequest()) }
                                            .onFailure {
                                                if (it is kotlinx.coroutines.CancellationException) throw it
                                                vm.scope.launch { vm.snackbarHostState.showSnackbar(it.message.orEmpty()) }
                                            }
                                    }
                                },
                                onCancel = { vm.operations.cancel() })

                            Tab.Backfill -> BackfillPanel(
                                state = vm.backfillState,
                                onStateChange = setBackfillState,
                                isRunning = vm.operations.isRunning,
                                onRun = {
                                    vm.operations.launch {
                                        vm.backend.backfill(
                                            BackfillRequest(
                                                vm.backfillState.input,
                                                vm.backfillState.replacements,
                                                vm.backfillState.mode.key,
                                            ),
                                        )
                                    }
                                })

                            Tab.Patch -> PatchPanel(
                                state = vm.patchState,
                                onStateChange = setPatchState,
                                isRunning = vm.operations.isRunning,
                                onCreate = {
                                    vm.operations.launch {
                                        vm.backend.createPatch(vm.patchState.create.toBackendRequest())
                                    }
                                },
                                onApply = {
                                    vm.operations.launch {
                                        vm.backend.applyPatch(vm.patchState.apply.toBackendRequest())
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

