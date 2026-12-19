# DSA Visualizer

An IntelliJ IDEA plugin that shows what your algorithm is doing **right in the editor**: the arrays and
strings your method works on, drawn as cells, with arrows for every pointer and index variable
(`left`, `right`, `i`, `j`, `mid`, `slow`, `fast`, …).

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
- **Pointer detection.** Variables used as `arr[x]` / `s.charAt(x)` are linked to their array, and
  common pointer names are recognised.
- Works with JUnit tests run directly or through Gradle. Your own breakpoints are muted during a
  recording, so it runs straight through.

## Requirements and limitations

- IntelliJ IDEA **2025.3 or newer** (Community or Ultimate).
- **Java only for now** (ints, chars, arrays and Strings in the current file's classes).
  Kotlin, Python, Go and Rust are on the roadmap.
- Replay records at most 5,000 steps.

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

- [ ] Kotlin
- [ ] Python (PyCharm / Python plugin)
- [ ] Go (GoLand / Go plugin)
- [ ] Rust (RustRover)
- [ ] Linked lists, trees and 2D grids
- [ ] Publish to the JetBrains Marketplace

## Contributing

Issues and pull requests are welcome. If a visualisation looks wrong, please open an issue with
the snippet of code you ran and a screenshot.

## License

[MIT](LICENSE)
