# MCT GUI & Android Notes

> Previous GUI RPC/KSP designs are superseded. Use handwritten Web proxies and Worker dispatch. Web migration target: reuse the complete shared App, navigation, controllers and panels on all three platforms. Keep the Web RPC client in gui-service-web and both Worker roles in gui-worker.

Applies to `gui/` (Compose Multiplatform, Material 3) and `gui-android/` (Android APK).

## Targets, Source Sets & Dependencies

- `gui` targets `jvm("desktop")`, Android and `wasmJs`:
  - `commonMain` (`src/commonMain/kotlin`) is the real shared UI: `App`, all pages/components/state, `GuiTheme`, portable models and the `GuiBackend` interface. All three targets compile it.
  - `jvmSharedMain` (`src/jvmSharedMain/kotlin`, `desktopMain` + `androidMain`): `DirectGuiBackend`, the in-process service implementations that use `:mct`, `:extra`, `:cli`, in-process CLI runner, JVM settings store. Created manually and wired with `dependsOn(commonMain)`; **do not** also add its `srcDir` to the platform source sets.
  - `wasmJsMain`: browser entry (`ComposeViewport` → shared `App`), web title bar, `WebGuiBackend` binding, directory metadata cache, `localStorage` settings store, platform file dialogs.
  - `gui-service`: GUI contracts and RPC payloads. Reuse the CLI project configuration and extra translation models. Preserve literal environment variable references when editing.
  - `gui-service-web`: browser RPC proxy, Worker client, directory authorization and cancellation. Define request and response types once in `gui-service` Wasm `RpcInvocations`. Transfer CBOR payloads as ArrayBuffers and structured-clone directory handles.
  - Browser integration test: run `:gui-service-web:compileTestDevelopmentExecutableKotlinWasmJsOptimize :gui-worker:wasmJsBrowserDevelopmentWebpack`. Bundle the optimized test entry `mct-gui-service-web-test.mjs` for the browser. Serve the Worker bundle under `./worker/` on a cross-origin isolated localhost page and await the test module's `testDirectoryWorker(null)` export. Pass a world ZIP URL to also check downloads. The Kotlin test creates and removes a temporary OPFS directory.
  - `gui-worker`: one Wasm executable with compute and fs roles. The compute Worker calls MCT through Okio using SharedArrayBuffer and Atomics.wait. The fs Worker accesses the authorized directory on demand. Moves copy then delete. Serve via HTTPS or localhost with Cross-Origin-Opener-Policy same-origin and Cross-Origin-Embedder-Policy require-corp. Keep the Worker free of Compose, Skiko and JVM dependencies. Project files use the shared CLI MCTToml format through gui-service-core. Remote downloads need CORS permission.
  - `gui-service-core`: portable JVM and Wasm implementations of extraction, pattern composition and file writes.
  - `desktopMain`: Compose `Window`, window chrome/dragging, Win32 native frame, Skia decode, wallpaper lookup.
  - `androidMain`: `ComponentActivity` entry composable, Android top bar, `BitmapFactory` decode, `content://` resolution, gesture-bar inset.
- **Transparent service boundary**: UI code calls `GuiBackend` only; never postMessage/OPFS/RPC/file handles from a composable. `AppViewModel` creates the backend through `platform.createGuiBackend(...)`; events (log/progress/tokens/reasoning) arrive through `BackendEvent`.
- Web: `GuiTheme(contentShape = RectangleShape)` (no rounded window surface); the shared top bar stays (no window controls).
- `libs.kiteimage` / `libs.kiteimage.compose` are wasm-capable and live in `commonMain`; `mct`/`cli` still must not depend on them (`:mct` has native targets).
- Desktop packaging: `desktopMain` uses the host Skiko runtime. Keep `libs.versions.skiko` aligned with Compose's `skiko-awt`. Only `shadowJar` adds other native runtimes via `portableDesktopPlatforms`. Desktop classpaths exclude `skiko-awt-runtime-all`, and `shadowJar` strips macOS x64 and Windows ARM64 libraries and checksums.
- `gui-android`: uses `com.android.application` with AGP 9 built-in Kotlin (**do not** apply `org.jetbrains.kotlin.android`), `applicationId` `io.github.iakariak.mct`, `minSdk = 26` (Mordant JVM dex floor), `compileSdk`/`targetSdk = 36` (with `android.experimental.disableCompileSdkChecks`), `coreLibraryDesugaring`, JVM target 25. Release APK uses ProGuard and debug signing (sideloaded from CI).

## Architecture & UI Constraints

- Keep long-running work behind `GuiBackend` (direct on JVM, Worker on Web), invoked from `AppViewModel` / controllers, never inside composables. On desktop, `Dispatchers.Main` uses `kotlinx-coroutines-swing`.
- Settings live in `~/.mct/*.json` on JVM and in `localStorage` on Web (`SettingStore`).
- Settings live under `~/.mct/`: `api-settings.json` and `theme-settings.json`.
- **Android top bar**: intentionally has no window controls and is not draggable; keep window chrome in `desktopMain`.
- **Adaptive shell (`components/AppShell.kt`)**: switches by measured `maxWidth`/`maxHeight` (height first, not `WindowSizeClass`):
  - `height < 480dp`: short bottom bar (icon over label), console always collapsed.
  - `width < 600dp`: short bottom bar (icon beside label), toggleable console pane.
  - otherwise: standard Material `NavigationRail` (all 7 tabs), toggleable console pane.
- **Navigation (`components/NavigationArea.kt`)**: built on `NavigationSuiteScaffoldLayout`. Rail uses Material's `NavigationRail`; floating bar (`ScaffoldingNavigationBar`) keeps a bounded `fillMaxWidth` container and scrolls the inner item row with a shared `BarSelectionPill`.
- **Android insets**: `MainActivity` enables edge-to-edge; `AndroidTitleBar` handles status-bar inset; `shellBottomInsetPadding()` (`platform/ShellInsets.kt`) applies inside `App`'s root box around `AppShell` with `RectangleShape`.
- **Project tab (`pages/ProjectNavigationHost.kt`)**: Navigation 3 `NavDisplay` driven by `ProjectController.opened` (overview is the permanent base entry). `ProjectInitDialog` is rendered as a sibling of `NavDisplay` controlled by `ProjectController.isInitDialogVisible`.
- **Android file paths**: every picker result **must** go through `platformPathOf` (decodes `content://` to `/storage/...` via `PlatformFile.uriToRealPath()`; `AllFilesAccessGate` requests `MANAGE_EXTERNAL_STORAGE` on API 30+). Never call `PlatformFile.absolutePath()` directly at call sites, and never stage picked files into app storage.
- **Toolbox (`pages/ToolboxPanel.kt`)**:
  - Format conversion uses the in-process CLI on JVM and IRElement in the Web Worker.
  - Map viewer/editor (`MapToolController`) renders previews from `MapFile.data.colors` via `KiteImage` (showing quantized colors, never the raw picked image).
  - Report modal tool outcomes inside the dialog (e.g., `MapToolController.status`), not via snackbar (dialogs cover snackbars); still log stack traces to the console panel.
