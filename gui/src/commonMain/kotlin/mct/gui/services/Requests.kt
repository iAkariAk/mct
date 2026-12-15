package mct.gui.services

import mct.gui.model.*
import mct.gui.service.*

/** Maps panel state onto the wire contracts; kept together so the UI call sites stay one-liners. */

fun ExtractState.toBackendRequest(): ExtractRequest = ExtractRequest(
    input = input,
    output = output,
    mode = mode.key,
    patterns = patterns.snapshot(),
    prettyOutput = GuiSettings.prettyOutput,
)

private fun TranslateState.aiSettings(): AiSettings = AiSettings(
    apiUrl = apiUrl.ifBlank { null },
    token = apiToken,
    model = model,
    useStreamApi = GuiSettings.useStreamApi,
    temperature = GuiSettings.temperature,
    tokenThreshold = GuiSettings.tokenThreshold,
    concurrency = GuiSettings.concurrency,
    prettyOutput = GuiSettings.prettyOutput,
)

fun TranslateState.toBackendRequest(): TranslateRequest = TranslateRequest(
    input = input,
    output = output,
    mappingOutput = mappingOutput,
    termOutput = termOutput,
    termPath = existingTermPath.ifBlank { null },
    cachesPath = cachesPath.ifBlank { null },
    literatureStyle = literatureStyle,
    targetLanguage = targetLanguage,
    handleGradientAggressively = handleGradientAggressively,
    mapInfo = mapInfo,
    extraPrompts = extraPrompts.ifBlank { null },
    staticChecking = staticChecking,
    dataVersion = dataVersion.toIntOrNull(),
    engine = engine.name.lowercase(),
    api = ApiTranslateSettings(
        kind = api.kind.key,
        sourceLanguage = api.sourceLanguage,
        targetLanguage = api.targetLanguage,
        url = api.url,
        token = api.token,
        appId = api.appId,
        region = api.region,
        maxRetry = api.maxRetry,
        concurrency = GuiSettings.concurrency,
        concurrentByKind = GuiSettings.concurrentByKind,
    ),
    ai = aiSettings(),
    prettyOutput = GuiSettings.prettyOutput,
)

fun TermExtractState.toBackendRequest(): TermExtractRequest = TermExtractRequest(
    input = input,
    output = output,
    termPath = existingTermPath.takeIf { it.isNotBlank() },
    targetLanguage = targetLanguage,
    literatureStyle = literatureStyle,
    mapInfo = mapInfo,
    extraPrompts = extraPrompts.ifBlank { null },
    ai = AiSettings(
        useStreamApi = GuiSettings.useStreamApi,
        temperature = GuiSettings.temperature,
        tokenThreshold = GuiSettings.tokenThreshold,
        concurrency = GuiSettings.concurrency,
        prettyOutput = GuiSettings.prettyOutput,
    ),
)

fun PatchCreateState.toBackendRequest(): PatchCreateRequest = PatchCreateRequest(
    input = input,
    mapping = mapping,
    output = output,
    kind = kind.value.name,
    format = format.name.lowercase(),
    validation = validation,
    patterns = patterns.snapshot(),
    prettyOutput = GuiSettings.prettyOutput,
)

fun PatchApplyState.toBackendRequest(): PatchApplyRequest = PatchApplyRequest(
    input = input,
    patch = patch,
    format = format.name.lowercase(),
    strategy = strategy.name,
)
