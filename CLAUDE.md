# DSA Visualizer (IntelliJ plugin, formerly Pointer Arrows)

Draws arrays and pointer arrows (left/right/i/j/mid…) in the editor for Java, Kotlin, Python, Go, Rust.
The core is platform-only (XDebugger API); Java/Kotlin get a faster JDI backend through the optional
`com.intellij.java` dependency (`META-INF/dsa-visualizer-java.xml`). Never reference Java-plugin classes
(`com.intellij.debugger.*`, `com.sun.jdi.*`, `PsiJavaFile`...) outside the Java backend files listed below,
or the plugin breaks in PyCharm/GoLand/RustRover.
- Live mode: while debugging, arrows are drawn at every pause (`SessionWatcher`).
- Replay mode: **Run with Arrows** (editor right-click, gutter ▶ menu, Run menu, Tools menu, Ctrl+Alt+Shift+R) runs the test under the caret in the
  debugger without stopping; `Recorder` puts silent JDI breakpoints on every line of the current file's
  classes and snapshots each frame; the *DSA Visualizer* tool window (`ReplayPanel`) replays the steps.

## Layout (src/main/java/dev/dsavisualizer)
Core (any IDE):
- `LanguageSupport` – extension point `dev.dsavisualizer.languageSupport`; every method has a generic fallback.
- `FrameSnapshot` – ints + arrays/strings of one frame. `XValueFrameReader` fills it from the debugger's
  Variables tree (async XValue API; parses PyCharm/GoLand/LLDB presentations). `XFrames` – stack depth, method key.
- `CodeAnalysis` – which vars index which array, referenced names, anchor lines. `fromText` = regex over the
  enclosing function (found by PSI class name: PyFunction, GoFunctionDeclaration, RsFunction, KtNamedFunction...).
- `RecordingPlan` / `Recording` – what Run with Arrows records. `BreakpointRecordingPlan` + `XRecording` – generic:
  a breakpoint on every line where the language accepts one, snapshot + resume at each pause, removed afterwards
  (leftovers from a crash are tracked in PropertiesComponent and removed on the next debug session).
Java backend (only loaded with the Java plugin):
- `JavaLanguageSupport` – registers the below. `JavaCodeAnalysis` – Java PSI (`arr[x]`, `s.charAt(x)`, `list.get(x)`).
- `FrameReader` – JDI: ints, arrays, Strings, ArrayList/listOf, boxed ints. `Recorder` – silent JDI breakpoints.
- `JavaClasses` – JVM class names of a Java/Kotlin file (PsiClassOwner, Kotlin light classes).
- `ArrowsPresenter` + `ArrowsRenderer` – block inlays: cells, indices, arrows, labels.
- `Recorder`, `ReplayPanel`, `ReplayToolWindowFactory`, `RunWithArrowsAction` – replay mode.
- `StructuresCanvas` – the replay panel's left side: arrays/lists/stacks/queues/heaps, grids, linked lists,
  trees, maps (from `FrameSnapshot.grids/maps/nodes/refs`). `ReplayPanel` adds the variables table + call stack.
- `FrameReader` reads collections and linked nodes through fields only (never invokes methods in the target VM).
- Tests: `FrameReaderJdiTest` runs `samples/` under JDI, checks the snapshots and paints the canvas to
  `build/reports/dsa-canvas/*.png` (look at them after changing the canvas). Needs a JDK in JAVA_HOME.
- `ArrowsExecutor` + `ArrowsRunner` – a custom executor ("Run with Arrows" next to Run/Debug in the gutter
  and Run menus); the runner arms the recording plan for the open file and hands off to the Debug executor.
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
- Tests: `gradlew test` – `XValueFrameReaderTest` (fake PyCharm/GoLand/RustRover values), `CodeAnalysisTest`
  (Python/Go/Rust as text, Kotlin and Java with real PSI).
- Before shipping, check that no core class references the Java backend or `com.intellij.debugger`/`com.sun.jdi`
  (e.g. `javap -v` on build/classes), so the plugin still loads in PyCharm/GoLand/RustRover.
