# DSA Visualizer (IntelliJ plugin, formerly Pointer Arrows)

Draws arrays and pointer arrows (left/right/i/j/mid…) in the editor for Java code.
- Live mode: while debugging, arrows are drawn at every pause (`SessionWatcher`).
- Replay mode: **Run with Arrows** (editor right-click, gutter ▶ menu, Run menu, Tools menu, Ctrl+Alt+Shift+R) runs the test under the caret in the
  debugger without stopping; `Recorder` puts silent JDI breakpoints on every line of the current file's
  classes and snapshots each frame; the *DSA Visualizer* tool window (`ReplayPanel`) replays the steps.

## Layout (src/main/java/dev/dsavisualizer)
- `FrameReader` / `FrameSnapshot` – read ints, arrays, Strings from a JVM frame (JDI).
- `CodeAnalysis` – PSI: which vars index which array (`arr[x]`, `s.charAt(x)`), where to anchor the block.
- `ArrowsPresenter` + `ArrowsRenderer` – block inlays: cells, indices, arrows, labels.
- `Recorder`, `ReplayPanel`, `ReplayToolWindowFactory`, `RunWithArrowsAction` – replay mode.
- `ArrowsExecutor` + `ArrowsRunner` – a custom executor ("Run with Arrows" next to Run/Debug in the gutter
  and Run menus); the runner is a `GenericDebuggerRunner` that arms the recorder for the open Java file.
- `DebuggerListener`, `PointerArrowsService`, `PointerArrowsSettings`, `ToggleArrowsAction` – wiring.

## Dev loop
- Build: `gradlew.bat buildPlugin` → `build/distributions/dsa-visualizer-*.zip`
- Try it: `gradlew.bat runLocalIde` opens a sandbox of an installed IntelliJ with the plugin, using
  `localIdePath` / `runIdeProject` from the git-ignored `local.properties` (see README).
  `gradlew.bat runIde -PrunIdeProject=<path>` does the same on the downloaded
  2025.3.1. Right-click inside a test → Run with Arrows.
- Logs of the sandbox IDE: `.intellijPlatform/sandbox/dsa-visualizer/IU-*/log_runLocalIde/idea.log`
  (or `log_runIde` for runIde); search for `dev.dsavisualizer`.
- Installable zip: copy of `build/distributions/*.zip` in `dist/`.
- Debug the plugin itself: run the `runIde` Gradle task in Debug mode from IntelliJ and set breakpoints here.
- Target: IntelliJ 2025.3+ (`platformVersion` in gradle.properties, `sinceBuild` 253). Java 21.
- Pointer-name heuristic: `POINTER_NAME` regex in `ArrowsPresenter`.
