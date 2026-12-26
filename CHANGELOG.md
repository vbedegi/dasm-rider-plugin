# Changelog

All notable changes to the dasm plugin. Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), versions: [Semantic Versioning](https://semver.org/).

## Unreleased

## 0.1.6 - 2026-12-26

### Added

- Memory tab, Charset view: the grid size (columns × rows, e.g. 32 × 8, or 40 × 25 for a whole bitmap) and the order of the characters (by rows or by columns) can be set; the lines between the characters can be switched off (Gaps).

### Changed

- The Memory tab remembers its settings per project: the open view, the hex view's address and bank, the charset view's address, Follow TED, multicolor, zoom, grid and gaps. Switching Follow TED off brings back your own address and mode.

## 0.1.5 - 2026-12-18

### Added

- Debugger: values inline in the editor while stopped (the IDE's "Show values inline"): the registers at the end of the line about to run, as `A:41 X:00 Y:03 ..-..I..` (the state before it), and the current value (hex) of the symbols read or written on the lines around it (`lda counter` → its byte, `lda (ptr),y` → the pointer word).

## 0.1.4 - 2026-12-18

### Added

- "Create label" quick fix (Alt+Enter) on an undefined symbol: adds the label on a new line right below the use, with a colon if the file's labels have one.
- Completion at column 0 offers the names used but not defined in that scope (global names, `.local` names of the same SUBROUTINE, `name$` names of the same scope).
- "Change to '…'" quick fixes for typos: on an undefined symbol, similar names visible there (also a different case); on an unknown instruction, similar mnemonics, directives and macros (`ldaa` → `lda`, the typed case kept).
- Alt+Enter on a number converts it to hex, decimal or binary (`255` ↔ `$ff` ↔ `%11111111`), same value; hex digit case from the code style, or the file's own.
- Block keywords are highlighted together with the caret on one of them: `mac`/`endm`, `if`/`else`/`endif`, `repeat`/`repend`.
- Live templates (Settings → Editor → Live Templates → dasm): `mac`, `if`, `ife` (if / else), `rep` (repeat), typed on an indented line, and `sub` (subroutine) at column 0.
- Navigate → Go to 6502 Address: jumps to the source line that produced an address in the last build (`1067`, `$1067`, `0x1067`, `#4199`); also from the middle of an instruction, and names the macro call for code from a macro.
- Optional address column in the gutter (right-click the gutter → Show 6502 Addresses): each code line's address from the last build, `+` when there are more (macros, REPEAT), grey after the sources changed.

### Fixed

- A macro call with a label in front (`.done  popregs`) is recognised as a macro call: breakpoints, cycle counts and the debugger's current line no longer land on the first lines of the file there.

## 0.1.3 - 2026-12-09

### Added

- Debugger hover also works on address numbers in instruction operands (`lda $ff07`, `sta ($fb),y`): it shows the byte and word there, like for a label. Not for immediates (`lda #$07`), directives (`dc.b $20`, `org $1000`) or macro calls.

## 0.1.2 - 2026-12-06

### Changed

- Completion no longer pops up where no symbol can go: right after a number (`lda #0`, `lda $12`, `lda $`) and after the comma before an index register (`lda $1299,`, `lda ($12),`).

## 0.1.1 - 2026-12-05

### Changed

- VICE starts the program by injecting it into RAM at READY, without the drive's loading phase (`-autostartprgmode 1`; override in the run configuration's VICE arguments).

## 0.1.0 - 2026-12-05

First release.

### Added

- Syntax highlighting for dasm sources (`.asm`, `.inc`): labels, local labels, 6502 / undocumented / 65C02 mnemonics, directives, numbers, strings, macro arguments, comments.
- Navigation following dasm's scoping: go to definition, find usages, rename, structure view, Go to Symbol, `INCLUDE` / `INCBIN` / `INCDIR` paths.
- Completion of labels, constants, macros, mnemonics and directives.
- Warnings: undefined symbol, unknown instruction or macro, duplicate label.
- Formatting (Reformat Code) that never changes the assembled binary.
- 6502 cycle counts at the end of instruction lines and for a selection.
- dasm run configuration: build with dasm, run in VICE (with labels and gutter breakpoints) or yape.
- Debugging in VICE through its binary monitor: breakpoints, stepping, registers, watches, a Memory tab (hex and character set views), memory watchpoints.
