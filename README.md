# DSA Visualizer

A JetBrains IDE plugin that shows what your algorithm is doing **right in the editor**: the arrays, lists and
strings your function works on, drawn as cells, with arrows for every pointer and index variable
(`left`, `right`, `i`, `j`, `mid`, `slow`, `fast`, …).

Works with **Java, Kotlin, Python, Go and Rust** in IntelliJ IDEA, PyCharm, GoLand and RustRover.

Built for two-pointer, sliding-window, binary-search and other LeetCode-style problems.

<!-- TODO: add a GIF: docs/demo.gif -->
> 📸 *Demo GIF coming soon.*

## Features

- **Run with Arrows: record and replay.** Put the caret in a test or `main` method and choose
  *Run with Arrows* (editor right-click, the green ▶ in the gutter, the Run menu, or `Ctrl+Alt+Shift+R`).
  The program runs to the end without stopping, while every line of the current file is recorded.
  Then scrub through it in the **DSA Visualizer** tool window: a slider plus ⏮ ◀ Back / ▶ Play / Step ▶ ⏭.
- **The editor stays where you put it.** Replay highlights the executed line and moves the arrows. It never
  scrolls or moves your caret, and a marker in the scrollbar shows where the current line is.
- **Changed cells are highlighted** between steps of the same call, so you can see writes and swaps.
- **Live mode while debugging.** During a normal debug session, arrows are drawn at every pause.
  Toggle it with *Tools → Show Arrows While Debugging*.
- **Pointer detection.** Variables used as `arr[x]`, `s.charAt(x)`, `list.get(x)`, `s.as_bytes()[x]` or
  `s.chars().nth(x)` are linked to their array, and common pointer names are recognised.
- **Java and Kotlin**: JUnit tests or `main`, run directly or through Gradle. Recording uses silent JDI
  breakpoints, so the program never stops, and your own breakpoints are muted for the run.
  Arrays, `ArrayList`/`listOf(...)`, Strings and boxed ints are shown.
- **Python, Go, Rust** (and other languages whose debugger runs inside the IDE): pytest/unittest/scripts,
  `go test`/`main`, `cargo test`/`main`. Lists, tuples, slices, arrays, `Vec`s and strings are shown.
  Recording puts a temporary breakpoint on every line of the file and resumes at each one, so you will see
  the editor follow along while it records; the breakpoints are removed when the run ends.

## Requirements and limitations

- A JetBrains IDE **2025.3 or newer**: IntelliJ IDEA (Java, Kotlin; Python with the Python plugin;
  Go/Rust with their plugins), PyCharm, GoLand, RustRover, CLion.
- Only the file you run with arrows is recorded (its functions, whoever calls them).
- Replay records at most 5,000 steps for Java/Kotlin and 3,000 for other languages.
- Python/Go/Rust recording is slower than Java (the debugger stops at each line): roughly
  10–50 steps a second.

## Install

1. Download the latest `dsa-visualizer-*.zip` from [Releases](https://github.com/bukinator-dev/dsa-visualizer/releases),
   or build it yourself (below).
2. In IntelliJ IDEA: *Settings → Plugins → ⚙ → Install Plugin from Disk…*, pick the zip, restart.

## Build and run from source

Requires JDK 21.

```bash
./gradlew buildPlugin          # → build/distributions/dsa-visualizer-<version>.zip
./gradlew runIde               # sandbox IntelliJ (downloads 2025.3.1) with the plugin installed
./gradlew runIde -PrunIdeProject=/path/to/java/project
```

To use an IntelliJ you already have installed instead of downloading one, create `local.properties`:

```properties
localIdePath=/path/to/IntelliJ IDEA
runIdeProject=/path/to/java/project
```

and run `./gradlew runLocalIde`.

## Roadmap

- [x] Kotlin
- [x] Python (PyCharm / Python plugin)
- [x] Go (GoLand / Go plugin)
- [x] Rust (RustRover)
- [ ] Linked lists, trees and 2D grids
- [ ] Publish to the JetBrains Marketplace

## Contributing

Issues and pull requests are welcome. If a visualisation looks wrong, please open an issue with
the snippet of code you ran and a screenshot.

## License

[MIT](LICENSE)
