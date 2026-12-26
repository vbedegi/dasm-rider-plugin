# dasm Assembler (6502) — JetBrains plugin

Rider / IntelliJ plugin for the [dasm](https://dasm-assembler.github.io/) 6502 macro assembler: editing, building with dasm, running and debugging in VICE.

Works in Rider and IntelliJ IDEA 2024.2 or newer (checked with Rider 2025.2 and IDEA 2025.3). Files: `.asm`, `.inc`. Plugin ID `io.github.vbedegi.dasm`.

## Installing

Download the zip from the [latest release](../../releases/latest), then in Rider (or IDEA): Settings → Plugins → ⚙ → **Install Plugin from Disk…** → pick the zip, restart. Open your sources with File → Open on the folder.

Disable mike42's "6502 Assembly" plugin if it is installed (it also claims `.asm` and `.inc`), and uninstall plugin builds from before 0.1.0 (ID `org.dasm.lang`).

## Features

### Editing
- **Syntax highlighting**: labels, local labels (`.loop`, `1$`), mnemonics (6502, undocumented opcodes, 65C02), directives, numbers, strings, macro arguments (`{1}`), comments (`;` and `/* */`). Colours: Settings → Editor → Color Scheme → dasm.
- **Navigation**: go to definition (labels, constants, macros, `INCLUDE` / `INCBIN` / `INCDIR` paths), find usages, rename, structure view, Go to Symbol. Follows dasm's scoping: `.local` labels per `SUBROUTINE`, `name$` labels between global labels, case-insensitive macro names, symbols across `INCLUDE`d files.
- **Completion** of labels, constants, macros, mnemonics and directives.
- **Warnings**: undefined symbol, unknown instruction or macro, duplicate label (Settings → Editor → Inspections → dasm).
- **Formatting** (Reformat Code, also on a selection): labels in column 0, mnemonics and directives in a fixed column, macro / IF / REPEAT bodies indented. Settings → Editor → Code Style → dasm. Never changes the assembled binary (tested with dasm).
- **Cycle counts**: 6502 cycles at the end of each instruction line (`4c`; `4-5c`: +1 on a page cross; `2/3c`: branch not taken / taken), and right-click → **Count 6502 Cycles** on a selection. Taken from the last build's listing, so the addressing mode is the one dasm chose; an edited line shows no count until the next build, `~` means the sources changed since the build. CPU cycles only (no TED cycle stealing); `processor 6502` only. Switch off: Settings → Editor → Inlay Hints → Other → dasm.
- Ctrl+/ toggles `;` comments.

### Building and running
A **dasm** run configuration (Run → Edit Configurations → + → dasm, or right-click a source → Run) assembles the main file to `<main>.prg`, `.lst` and `.sym` next to it; dasm errors are clickable. It can then start an emulator:
- **VICE**, with the program's labels loaded into VICE's monitor, your gutter breakpoints set as VICE breakpoints, and extra monitor commands of your choice. The program is injected into RAM at READY and run, without the drive's loading (`-autostartprgmode 1`; override in the configuration's VICE arguments);
- **yape**.

Paths to dasm, VICE (e.g. `xplus4.exe`) and yape: Settings → Tools → dasm, or per run configuration.

### Debugging in VICE
**Debug** on the same run configuration builds, starts VICE with its binary monitor and connects the IDE debugger:
- **breakpoints** in the gutter (also inside macros and included files), with log-only and disabled breakpoints;
- **stepping**: step over (JSR and macro calls), step into, step out, run to cursor, pause; the current line follows the PC through macro expansions;
- **registers and flags**, **watches** on labels and expressions (`screen+40`, `$d0`, `table,16` for a range);
- **Memory tab**: a hex view of the whole 64 KB (CPU view, RAM, ROM, I/O) with changed bytes highlighted, and a character set view that follows the TED registers or shows any address (hires / multicolour, zoom, grid size such as 16×16, 32×8 or 40×25 for a whole bitmap, characters by rows or by columns, with or without gaps); the settings are remembered per project;
- **memory watchpoints**: stop when an address or range is written or read (Run → View Breakpoints → + → dasm Memory Watchpoints, or select bytes in the hex view → right-click → Stop on Write / Read). The stop shows the instruction that did the access.

Tested with VICE 3.9 `xplus4` (Commodore Plus/4). Other VICE emulators speak the same monitor protocol but are untested; the character set view reads the Plus/4's TED registers.

## Releasing

Changes go into the `Unreleased` section of [CHANGELOG.md](CHANGELOG.md) as they are made. The version lives in `gradle.properties`.

```sh
./release.sh                  # next patch version (0.1.0 -> 0.1.1); also: minor, major, or x.y.z
./release.sh minor --dry-run  # build and check only
```

The script (needs the GitHub CLI, `gh`) works out the next version from `origin/main`, refuses if local `main` isn't pushed or `Unreleased` is empty, shows the changelog, asks, then starts the **Release** workflow and follows it. The workflow can also be started by hand: GitHub → Actions → Release → Run workflow. It sets the version, turns `Unreleased` into the new version's section, builds, runs the tests (with dasm) and the Plugin Verifier, commits "Release 0.2.0", tags `v0.2.0` and creates the release with the zip and that changelog section as notes. Run `git pull` afterwards.

## Building from source

Needs **JDK 21** (`JAVA_HOME`). Gradle comes with the wrapper.

```sh
./gradlew build          # compile + tests
./gradlew buildPlugin    # build/distributions/dasm-rider-plugin-<version>.zip
./gradlew verifyPlugin   # Plugin Verifier against IDEA and, if installed, the local Rider
./gradlew runIde         # IntelliJ IDEA sandbox
./gradlew runLocalRider  # the locally installed Rider (-PlocalRiderPath=...)
```

The first build downloads IntelliJ IDEA (several GB) into the Gradle cache. In a sandbox, open a **copy** of your sources (e.g. `.scratchpad/sandbox-demo/`), not `src/test/testData/real/`: the IDE saves automatically.

**Tests** use the IntelliJ Platform test framework; fixtures are in `src/test/testData/` (`real/` holds a small sample program). Tests that run dasm (formatting keeps the binary, listing parsing, cycle counts) need it via `DASM_EXE` (or `C:\util\dasm.exe`) and are skipped otherwise. The debugger's run logic is tested against VICE's recorded event sequences.

## Credits

[mike42/6502-assembly-intellij](https://github.com/mike42/6502-assembly-intellij) (MIT, ca65) was used as a reference for the include graph and the mnemonic tables; no code was copied. dasm's syntax rules were checked against the [dasm sources](https://github.com/dasm-assembler/dasm). Cycle table from [oxyron.de](https://www.oxyron.de/html/opcodes02.html), cross-checked with [masswerk.at](https://www.masswerk.at/6502/6502_instruction_set.html).
