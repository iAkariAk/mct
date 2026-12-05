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
import arrow.core.raise.either
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mct.gui.components.AppShell
import mct.gui.components.FunctionSurface
import mct.gui.components.LogConsole
import mct.gui.model.*
import mct.gui.pages.*
import mct.gui.platform.revealInFileExplorer
import mct.gui.platform.shellBottomInsetPadding
import mct.gui.services.*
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
                    AppContent(vm)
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
                            context(vm.env) {
                                when (operation) {
                                    ToolboxOperation.PointerTest -> {
                                        val result = runPointerTest(
                                            state.pointerKind.key,
                                            state.pointerPatternPath.takeIf { it.isNotBlank() },
                                            state.noBuiltin,
                                            state.pointerInput,
                                        )
                                        // Read state at write time: the panel stays usable during the run, so writing back the pre-run snapshot would revert edits.
                                        vm.toolboxState = vm.toolboxState.copy(pointerResult = result.toString())
                                    }

                                    ToolboxOperation.PatternInspect -> {
                                        val dump = inspectPattern(state.patternPatterns)
                                        vm.toolboxState = vm.toolboxState.copy(patternResult = dump)
                                    }

                                    // Preview derives its content from the field, so its branch is intentionally a no-op.
                                    ToolboxOperation.ComponentPreview -> Unit

                                    ToolboxOperation.Convert -> convertFormats(state.convert)
                                    // Only the load goes through this dispatch; the page's export/overwrite buttons act on the held map, not a one-shot form.
                                    ToolboxOperation.MapFile -> vm.mapTool.load(state.map.input)
                                    ToolboxOperation.ExportSnbt -> runExportSnbt(
                                        state.exportInput,
                                        state.exportOutput,
                                    )

                                    ToolboxOperation.FlattenPool -> flattenTextPool(
                                        state.poolInput, state.poolOutput, state.poolKind.key, state.poolSimply
                                    )

                                    ToolboxOperation.UnflattenPool -> unflattenTextPool(
                                        state.poolInput,
                                        state.mappingInput,
                                        state.poolOutput,
                                        state.dataVersion.toIntOrNull(),
                                    )

                                    ToolboxOperation.GenerateMtlx -> generateMtlxTemplate(
                                        state.poolInput, state.poolOutput, state.mtlxSource
                                    )

                                    ToolboxOperation.TranslateMtlx -> translateByMtlx(
                                        state.mtlxInput, state.poolInput, state.poolOutput
                                    )

                                    ToolboxOperation.ReplaceAll -> replaceAllExtractions(
                                        state.poolInput,
                                        state.poolOutput,
                                        state.replacement,
                                        state.dataVersion.toIntOrNull(),
                                    )

                                    ToolboxOperation.ExportSchema -> exportPatternSchema(
                                        when (state.schemaKind) {
                                            SchemaKind.Command -> PatternSchemaKind.Command
                                            SchemaKind.DataPointer -> PatternSchemaKind.DataPointer
                                            SchemaKind.CommandRegex -> PatternSchemaKind.CommandRegex
                                        },
                                        state.poolOutput,
                                    )

                                    ToolboxOperation.CommandTest -> {
                                        val matches = testCommandPatterns(
                                            state.commandInput,
                                            state.commandPatterns,
                                        )
                                        vm.toolboxState = vm.toolboxState.copy(
                                            commandResult = matches.joinToString("\n") {
                                                "[${it.start}, ${it.endExclusive}) ${it.content}"
                                            }.ifBlank { "未匹配到可提取文本。" },
                                        )
                                    }

                                    ToolboxOperation.DownloadOfficialLanguage -> either {
                                        downloadOfficialLanguages(
                                            state.officialMinecraftVersion,
                                            state.officialOutput,
                                            state.officialConcurrency.toInt(),
                                        )
                                    }.onLeft { vm.scope.launch { vm.snackbarHostState.showSnackbar(it.message) } }

                                    ToolboxOperation.CombineOfficialLanguage -> combineOfficialLanguages(
                                        state.officialSourceLanguage,
                                        state.officialTargetLanguage,
                                        state.poolOutput,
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
                                        context(vm.env) {
                                            runExtraction(
                                                vm.extractState.input,
                                                vm.extractState.output,
                                                vm.extractState.mode.key,
                                                vm.extractState.patterns,
                                            )
                                        }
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
                                        with(vm.env) {
                                            either {
                                                runTranslation(
                                                    input = vm.translation.state.input,
                                                    output = vm.translation.state.output,
                                                    mappingOutput = vm.translation.state.mappingOutput,
                                                    termOutput = vm.translation.state.termOutput,
                                                    termPath = vm.translation.state.existingTermPath.ifBlank { null },
                                                    cachesPath = vm.translation.state.cachesPath.ifBlank { null },
                                                    literatureStyle = vm.translation.state.literatureStyle,
                                                    targetLanguage = vm.translation.state.targetLanguage,
                                                    handleGradientAggressively = vm.translation.state.handleGradientAggressively,
                                                    mapInfo = vm.translation.state.mapInfo,
                                                    extraPrompts = vm.translation.state.extraPrompts.ifBlank { null },
                                                    staticChecking = vm.translation.state.staticChecking,
                                                    dataVersion = vm.translation.state.dataVersion.toIntOrNull(),
                                                    engine = vm.translation.state.engine,
                                                    api = vm.translation.state.api,
                                                    onFailure = {
                                                        vm.scope.launch {
                                                            vm.snackbarHostState.showSnackbar(it.message)
                                                        }
                                                    },
                                                    clientManager = vm.translation.clientManager,
                                                    onCancel = { _, salvaged ->
                                                        vm.logs.add(
                                                            LogEntry(
                                                                null,
                                                                "翻译被取消，已保存 ${salvaged.size} 条已翻译文本"
                                                            )
                                                        )
                                                    },
                                                )
                                            }
                                        }.onLeft { vm.scope.launch { vm.snackbarHostState.showSnackbar(it.message) } }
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
                                        context(vm.env) {
                                            runTermExtraction(
                                                clientManager = vm.translation.clientManager,
                                                input = vm.termExtractState.input,
                                                output = vm.termExtractState.output,
                                                termPath = vm.termExtractState.existingTermPath.takeIf { it.isNotBlank() },
                                                targetLanguage = vm.termExtractState.targetLanguage,
                                                literatureStyle = vm.termExtractState.literatureStyle,
                                                mapInfo = vm.termExtractState.mapInfo,
                                                extraPrompts = vm.termExtractState.extraPrompts.ifBlank { null },
                                                onFailure = {
                                                    vm.scope.launch {
                                                        vm.snackbarHostState.showSnackbar(it)
                                                    }
                                                },
                                            )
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
                                        runBackfill(
                                            vm.env,
                                            vm.backfillState.input,
                                            vm.backfillState.replacements,
                                            vm.backfillState.mode.key,
                                        )
                                    }
                                })

                            Tab.Patch -> PatchPanel(
                                state = vm.patchState,
                                onStateChange = setPatchState,
                                isRunning = vm.operations.isRunning,
                                onCreate = {
                                    vm.operations.launch {
                                        val state = vm.patchState.create
                                        context(vm.env) {
                                            createPatchFile(
                                                input = state.input,
                                                mappingPath = state.mapping,
                                                output = state.output,
                                                kind = state.kind,
                                                format = state.format,
                                                validation = state.validation,
                                                patterns = state.patterns,
                                            )
                                        }
                                    }
                                },
                                onApply = {
                                    vm.operations.launch {
                                        val state = vm.patchState.apply
                                        context(vm.env) {
                                            applyPatchFile(
                                                input = state.input,
                                                patchPath = state.patch,
                                                format = state.format,
                                                strategy = state.strategy,
                                            )
                                        }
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

