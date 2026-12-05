---
date: 2026-12-05
kind: chore
---

# A Checks block's test patterns are matched against real test classes before launch

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked.

A task's **Checks:** block (`docs/reference/verifying-a-task.md`, A Checks file) passes Gradle `--tests` patterns;
a pattern that matches no class runs zero tests, and depending on the task Gradle may report success or fail with "No
tests found", so a dead pattern reads as a real check. Wave 55's round-1 critic found three in one round: T443g's
`*AreaManifest*` (no such class; the walk's tests are `TileRowsTest` and `CellsTest`), T443h's `*Pin*` (two unrelated
classes), and T454's unnamed startup test.

A small tool (or a `tools/verify-task.ps1 -Checks <file> -ListOnly` mode) expands each pattern against the test
sources of the module it names and prints the classes it matches, so the coordinator runs it when writing the board
and the critic reads its output; a pattern matching nothing is flagged. New test classes a task will add are named in
its Owns line and listed as "to be added".
