package mct.worker

import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import mct.Env
import mct.EnvHolder
import mct.Logger
import mct.LoggerLevel
import mct.gui.service.*
import mct.gui.service.core.*
import mct.model.patch.PatchValidationFailureStrategy
import mct.model.patch.PathKind
import mct.util.BuilderMaker
import okio.Path.Companion.toPath

private class WorkerLogger(private val onLog: (LoggerLevel, String) -> Unit) : Logger(LoggerLevel.Verbose) {
    override fun log(level: LoggerLevel, message: String) = onLog(level, message)
}

internal fun serveCompute(scope: CoroutineScope) {
    val fs = DirectoryFileSystem()

    fun emit(level: LoggerLevel, message: String) {
        event(RpcCbor.encodeToByteArray<BackendEvent>(BackendEvent.Log(level.ordinal, message)))
    }

    val env = Env(
        fs = fs,
        logger = WorkerLogger(::emit),
    )

    val routes = Router(env) {
        val ai = WorkerAi(env)
        val project = WorkerProject(env)

        method(RpcInvocations.extract) { request ->
            extract(request)
        }

        method(RpcInvocations.backfill) { [val input, val replacements, val mode] ->
            backfillWorld(input, replacements, mode)
        }

        method(RpcInvocations.createPatch) { [val input, val mapping, val output, val kind, val format, val validation, val patterns, val prettyOutput] ->
            createPatch(
                input, mapping, output,
                PathKind.valueOf(kind),
                format, validation, patterns, prettyOutput,
            )
        }

        method(RpcInvocations.applyPatch) { request ->
            applyPatchFile(
                request.input, request.patch, request.format,
                PatchValidationFailureStrategy.valueOf(request.strategy),
            )
        }

        method(RpcInvocations.exportSnbt) { (val input, val output) ->
            exportSnbt(input, output)
        }

        method(RpcInvocations.pointerTest) { request ->
            pointerTest(
                request.kind, request.patternPath, request.noBuiltin, request.pointer
            )
        }

        method(RpcInvocations.flattenPool) { request ->
            (val input, val output, val kind, val simply) = request
            flattenPool(input, output, kind, simply, false)
        }

        method(RpcInvocations.unflattenPool) { request ->
            unflattenPool(
                request.input, request.mapping, request.output, request.dataVersion, false
            )
        }

        method(RpcInvocations.generateMtlx) { request ->
            generateMtlx(request.pool, request.output, request.source == "Mapping")
        }

        method(RpcInvocations.translateMtlx) { request ->
            translateMtlx(request.mtlx, request.pool, request.output, false)
        }

        method(RpcInvocations.replaceAll) { request ->
            replaceAll(
                request.input, request.output, request.replacement, request.dataVersion, false
            )
        }

        method(RpcInvocations.exportSchema) { request ->
            exportSchema(request.kind, request.output, false)
        }

        method(RpcInvocations.testCommandPatterns) { request ->
            val matches = commandTest(request.input, request.patterns)
            matches.joinToString("\n") { "[${it.second}, ${it.third}) ${it.first}" }.ifBlank { "未匹配到可提取文本。" }
        }

        method(RpcInvocations.inspectPattern) { request ->
            inspectPattern(request.patterns)
        }

        method(RpcInvocations.convert) { request ->
            convert(env, request)
        }

        method(RpcInvocations.downloadOfficialLanguages) { request ->
            require(request.concurrency > 0)
            arrow.core.raise.either {
                mct.extra.download.downloadOfficialLang(
                    request.version, request.output.toPath(), request.concurrency
                )
            }.fold({ error(it.message) }, {})
        }

        method(RpcInvocations.combineOfficialLanguages) { request ->
            combineLanguages(request.source, request.target, request.output, false)
        }

        method(RpcInvocations.loadMap) { path ->
            mct.map.MapFile.decodeFromFile(path.toPath())
        }

        method(RpcInvocations.saveMap) { (val path, val map) ->
            map.encodeToFile(path.toPath())
        }

        method(RpcInvocations.writeMapImage) { request ->
            writeAtomically(fs, request.path.toPath()) { temp -> fs.put(temp, request.bytes) }
        }

        method(RpcInvocations.browse) { fs.browse(it) }
        method(RpcInvocations.exists) { fs.exists(it.toPath()) }

        method(RpcInvocations.readBytes) { path ->
            readBytes(path)
        }

        method(RpcInvocations.translate) { request ->
            ai.translate(request)
        }

        method(RpcInvocations.extractTerms) { request ->
            ai.extractTerms(request)
        }

        method(RpcInvocations.probeAi) { settings ->
            ai.probe(settings)
        }

        method(RpcInvocations.configureAi) { settings ->
            ai.configure(settings)
        }

        method(RpcInvocations.optimizePrompt) { request ->
            ai.optimize(request)
        }

        method(RpcInvocations.initProject) { (val directory, val name, val source, val engine) ->
            project.init(directory, name, source, engine)
        }

        method(RpcInvocations.runProjectAction) { (val directory, val action) ->
            project.runAction(ai, directory, action)
        }

        method(RpcInvocations.readProjectConfig) { directory ->
            readProjectConfigFile(env, directory.toPath())
        }

        method(RpcInvocations.writeProjectConfig) { (val directory, val config) ->
            writeProjectConfigFile(env, directory.toPath(), config.withLiteralCredentials())
        }

        method(RpcInvocations.readProjectMappings) { (val directory, val path) ->
            project.readMappings(directory, path)
        }

        method(RpcInvocations.readProjectTerms) { (val directory, val path) ->
            project.readTerms(directory, path)
        }

        method(RpcInvocations.readProjectMissing) { directory ->
            project.readMissing(directory)
        }

        method(RpcInvocations.writeProjectMappings) { request ->
            (val directory, val path, val entries, val pretty) = request
            project.writeMappings(directory, path, entries, pretty)
        }

        method(RpcInvocations.writeProjectTerms) { request ->
            (val directory, val path, val entries, val pretty) = request
            project.writeTerms(directory, path, entries, pretty)
        }

        method(RpcInvocations.closeAi) { _ ->
            ai.close()
        }

    }
    ready(scope) { id, method, payload ->
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = routes.call(method, payload)
                ensureActive()
                reply(id, result)
            } catch (_: CancellationException) {
                fail(id, "已取消")
            } catch (e: Throwable) {
                val chain =
                    generateSequence(e) { it.cause }.joinToString(" <- ") { "${it::class.simpleName}: ${it.message}" }
                fail(id, chain + "\n" + e.stackTraceToString().take(900))
            }
        }
        val cancel: () -> Unit = { job.cancel() }
        cancel
    }
}

@BuilderMaker
private class Router {
    private val handlers = mutableMapOf<String, suspend (ByteArray) -> ByteArray>()

    inline fun <reified I, reified O> method(method: RpcInvocation<I, O>, crossinline handler: suspend (I) -> O) {
        check(method.name !in handlers)
        handlers[method.name] = { payload ->
            RpcCbor.encodeToByteArray(handler(RpcCbor.decodeFromByteArray<I>(payload)))
        }
    }

    suspend fun call(name: String, payload: ByteArray): ByteArray =
        handlers[name]?.invoke(payload) ?: error("未知方法 $name")
}

private fun Router(env: Env, builder: context(EnvHolder) Router.() -> Unit) = Router().apply {
    context(env) {
        builder()
    }
}