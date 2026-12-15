# MCT Agent Notes

MCT is a Kotlin Multiplatform toolkit for Minecraft hardcoded map translation: it extracts text from datapacks and region files (`.mca`) as `TextComponent`, translates/maps it, and backfills replacements. It also converts NBT/SNBT/JSON payloads and reads/writes Minecraft map files (`data/map_*.dat`) as images.

## Working Style

- Prefer code-backed answers pointing to exact file and function paths.
- Keep edits scoped. Do not revert unrelated local changes in the workspace.
- For analysis requests, answer analytically first unless edits are explicitly requested.
- For test cleanup, favor table-driven cases with failure aggregation over many tiny smoke tests.
- Use `rg` / `rg --files` for searches.
- **Minimal comments:** Do not narrate what the code does, add step-by-step commentary, write KDoc for self-explanatory declarations, or leave changelog/bug-fix notes in comments. Only add brief comments to explain *why* when an invariant, workaround, or edge case is genuinely non-obvious from the code.

## Maintaining `AGENTS.md`

When updating `AGENTS.md` (or module-level `AGENTS.md`):
- **Scope:** Keep root `AGENTS.md` to cross-module conventions, build/test commands, package index, and architectural invariants. Put GUI/Android-specific rules in `gui/AGENTS.md`, and put localized implementation quirks/bug-fix rationale in source code comments next to the code.
- **No PR archaeology:** State current invariants and constraints directly; do not log past bugs, experiments, or why deleted APIs used to exist.
- **Single source of truth:** Do not duplicate CLI flag tables or rules already documented in `skills/mct/references/` or `--help`; reference the authoritative file/command instead.
- **Portable:** Never hardcode machine-specific paths (e.g., local drive letters or checkout paths).
- **Stay synced:** Update or delete any entry that becomes contradicted by code, Gradle config, or CLI `--help`.

## Project Layout

```text
mct/          Core library: extraction, backfill, region/NBT/JSON/text/pointer/map/MTL
extra/        AI translation, term extraction, prompt optimization
cli/          Clikt/Mordant CLI (KMP: jvm + mingwX64 + linuxX64, wasmJs library)
cli-jvm/      JVM packaging for CLI: shadowJar, jpackage, GraalVM native-image
gui/          Compose Multiplatform GUI (desktop JVM + Android + Wasm); see gui/AGENTS.md
gui-android/  Android app module (APK: manifest, resources, icon, MainActivity); see gui/AGENTS.md
example/      Example pattern files (command.json, command_regex.json, cext.json)
skills/mct/   Agent skill for localizing Minecraft maps with MCT CLI
```

Module dependencies:

```text
extra       ──► mct
cli         ──► mct, extra
cli-jvm     ──► cli
gui         ──► mct, gui-service                       (shared UI, all targets)
gui (Wasm)  ──► gui-service-web
gui-service ──► cli, extra, mct (shared models)
gui-service-web ──► gui-service
gui-service-core ──► gui-service, mct
gui (JVM)   ──► gui-service-core, extra, cli                              (in-process direct backend)
gui-worker  ──► gui-service-core, extra                  (Wasm Worker)
gui-android ──► gui
```

## Build And Test

- **JVM tests by default:** Prefer running JVM unit tests (`:mct:jvmTest`, `:extra:jvmTest`, `jvmTest`). Do not run non-JVM platform tests (JS/Wasm/Native) unless the change specifically touches platform-specific code or the user explicitly asks for them.

```bash
# Unit tests (cli and gui have no unit test sources)
./gradlew :mct:jvmTest
./gradlew :extra:jvmTest
./gradlew jvmTest

# Compile & run
./gradlew compileKotlinJvm
./gradlew :gui:compileKotlinDesktop
./gradlew :gui:run
./gradlew :cli:jvmRun --args="kit map view -i map_0.dat -o map.png -f png"

# Packaging
./gradlew :cli:shadowJar                 # cli/build/libs/cli-0.0-SNAPSHOT-all.jar
./gradlew :gui:shadowJar
./gradlew :cli-jvm:shadowJar
./gradlew :cli-jvm:nativeCompile         # GraalVM native image
./gradlew :cli-jvm:jpackageImage
./gradlew :gui:compileAndroidMain
./gradlew :gui-android:assembleDebug
./gradlew :gui-android:installDebug
./gradlew :cli:linkReleaseExecutableMingwX64
./gradlew :cli:linkReleaseExecutableLinuxX64
./gradlew :gui:packageReleaseMsi
./gradlew :gui:packageReleaseDeb
./gradlew :gui:packageReleaseAppImage
```

- If Gradle fails on a cache lock file inside a sandbox, rerun the same command with escalated permissions instead of editing project files.
- If Git reports dubious ownership in a read-only environment, pass `-c safe.directory=<repo-root>`.

## CLI

Entry point: `cli/src/commonMain/kotlin/mct/cli/Main.kt` (`mct.cli.MainKt`). Top-level groups: `datapack`, `region`, `cext`, `kit`, `project`, `patch`, `test`.

- Authoritative option lists: run `mct <group> <command> --help`.
- Shared pattern options live in `BaseCliktCommand.withPattern()` (`cli/src/commonMain/kotlin/mct/cli/CommonCommand.kt`); project-mode pattern loading lives in `PatternsConfig.evaluate()` (`cli/src/commonMain/kotlin/mct/cli/cmd/project/ProjectConfig.kt`). See `skills/mct/references/workflow.md` for the full CLI flag and merge-semantics table.
- `kit convert` (`cli/src/commonMain/kotlin/mct/cli/cmd/kits/ConvertCommand.kt`) and `kit map view|edit` (`MapCommands.kt`) are thin wrappers over `mct.util.formatir.IRElement` and `mct.map`; keep behavior in the library, not the CLI.
  - `kit convert` traps: `-c/--compression` applies to **both** read and write (gzip NBT needs `-c gzip` even when outputting SNBT/JSON); `-of/--output-format` must be explicit (`auto` errors); `-r/--regex` scans `-id/--input-dir` and requires `-o` to be a directory; binary NBT (`-of nbt`) requires a single-entry root compound and writes non-atomically.
  - `kit map edit` is intentionally lossy (`MapColors.fromRGBArray` quantizes RGB into 61 base colors × 4 shades).

## Core Packages

- `mct.command`: Minecraft command parser (`MCCommand`), command extraction patterns, builtin command catalog.
- `mct.dp` / `mct.dp.mcjson` / `mct.dp.mcfunction` / `mct.dp.nbt`: datapack dispatch and per-format extractors/backfill.
- `mct.nbt`: NBT/SNBT extraction/backfill and builtin region/NBT patterns.
- `mct.cext`: path-regex custom extractor (`CextPattern`) and builtin opt-in presets.
- `mct.pointer`: `DataPointer`, `CompiledDataPointer`, pattern matching, replacement groups.
- `mct.region` / `mct.region.anvil`: `.mca` region/chunk loading, extraction, backfill, saving.
- `mct.map`: `MapFile` / `MapData` / `MapColors` (`data/map_*.dat` gzip NBT, 61×4 color quantization).
- `mct.model.text` / `mct.model.patch`: `TextComponent`, IR encoding/decoding, extraction/replacement models, `FormatKind`.
- `mct.mtl`: MTL/MTLX lexer, parser, AST, renderer, template generator, replacement.
- `mct.patch`: `.mctp` patch creation and application.
- `mct.kit`: text-pool flatten/unflatten and SNBT export helpers.
- `mct.serializer`: kotlinx.serialization config and custom serializers.
- `mct.util`: IO helpers, `Regex2` (multiplatform regex; prefer over platform regex APIs in common code), SNBT parser.
- `mct.util.formatir`: `IRElement` and serializers. **Invariant:** mutually recursive polymorphic descriptors must use `deferDescriptor { … }` (`mct/util/Util.kt`) to avoid class-init cycles / null descriptor NPEs.
- `extra.ai.translator`: AI translation, term extraction, cancellation, chunking.

## Architectural Invariants

### DataPointer & Pattern Matching
- `DataPointer` is an immutable cons-style path; `markMap`/`markArray` are cheap.
- `DataPointerPattern` is a sealed interface (`Equal`, `Right`, `Regex`; JSON discriminators `"equal"`, `"right"`, `"regex"`; all accept `negative` and `kind: ContentKind`).
- Use `DataPointer.matches(patterns)` at normal call sites, or compile once via `pointer.compile()` before calling `pattern.match(...)` / `CompiledDataPointer.matched(patterns)` (returns **first** match, so order matters).
- Do not introduce hot loops calling `pointer.encodeToString()` per pattern; keep simple matchers (`Right`, `Equal`) on the compiled path.
- `DataPointerReplacementGroup` is already a tree; optimize lookup by indexing tree levels into maps rather than changing its conceptual shape.

### Extraction `syntax` vs `format`
- `syntax` (`SnbtSyntaxKind?`): outer lexical form (`Compound`, `List`, `SingleQuoteString`, `DoubleQuoteString`, `LiteralString`).
- `format` (`FormatKind`): format of the **content inside quotes** when `syntax` is a quote kind, otherwise format of the slice itself (`plain_str`, `snbt_str`, `json_str`, `json_obj`, `nbt_obj`).
- Callers that know `syntax` **must** pass it to `String.inferFormatKind(json, syntax)` so quoted payloads are unquoted before probing.
- `FormatKind.validate` gates downstream parsing (`nbt_obj`/`snbt_str` → SNBT text component; `json_obj`/`json_str` → JSON text component; `plain_str` → any).
- `DatapackReplacement.MCFunction` stores only `indices` and final re-quoted `replacement` (`unquoted(syntax)` → replace → `doubleQuotedIfString(syntax)`), so `backfillMCFunction` only splices ranges.

### Performance
- Use coroutines for coarse-grained IO/network/GUI jobs with bounded concurrency; do not make fine-grained path traversal or pattern matching suspend-heavy.

## Test Conventions & Locations

- Builtin pattern tests: one table-driven `BuiltinSet` test per builtin set using a failure-aggregating helper (run all cases, collect all failures, call `fail(...)` once). Keep case names short and diagnostic.
- Command builtin tests: support both "at least one match" (expected omitted) and exact extracted content order (expected provided).
- Keep low-level DSL tests (`matchesRight`, `RegexPattern`, `PatternSet`, `compile`) separate from builtin-set coverage.
- MTL/MTLX high-value regressions: parse/render round-trips, escaping, mapping consistency, replacement shape preservation.

| Area | Files |
|---|---|
| DataPointer & patterns | `mct/src/commonTest/kotlin/mct/pointer/DataPointerTest.kt`, `DataPointerPatternTest.kt` |
| NBT builtin patterns | `mct/src/commonTest/kotlin/mct/nbt/NbtDataPointerPatternTest.kt`, `NbtCommandPatternTest.kt` |
| MCJSON builtin patterns | `mct/src/commonTest/kotlin/mct/dp/mcjson/MCJDataPointerPatternTest.kt`, `MCJStructurePatternTest.kt` |
| Command extraction | `mct/src/commonTest/kotlin/mct/command/CommandsTest.kt`, `CommandExtractPatternTest.kt`, `TypedArgSelectionsTest.kt` |
| TextComponent / SNBT | `mct/src/commonTest/kotlin/mct/model/text/TextComponentTest.kt`, `mct/src/commonTest/kotlin/mct/util/snbt/SnbtTest.kt` |
| Nonstandard JSON / Regex2 | `mct/src/commonTest/kotlin/mct/util/NonstandardJsonTest.kt`, `Regex2Test.kt` |
| Workspace / MTL / AI | `mct/src/commonTest/kotlin/mct/WorkspaceTest.kt`, `mct/src/commonTest/kotlin/mct/mtl/*Test.kt`, `extra/src/commonTest/kotlin/TranslatorTest.kt` |