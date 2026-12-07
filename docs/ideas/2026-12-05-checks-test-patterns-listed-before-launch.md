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

Plan: one pass by one implementer (Opus-class), a new `tools/check-test-patterns.py` and `tools/test_check_test_patterns.py`
(this project's tooling; a flag on `tools/verify-task.ps1` is left out so the 955-line script is not touched). The tool
reads a Checks file (shape: `docs/reference/verifying-a-task.md`, A Checks file), takes every `--tests <pattern>` in a
check's `run`, and expands each pattern (Gradle's `*` wildcard on class and method names) against the `*Test.kt` classes
under the `src/*Test/` folders of the module the `:module:` prefix names; it prints per pattern the classes it matches
as one JSON object and exits 1 when a pattern matches none, except names the task's Owns line lists as "to be added"
(passed as `--to-be-added <name>`). Run with `python -I`, offline, reading only. Verify: unit tests with a synthetic
module tree (a live pattern, a dead one, a to-be-added one) and one run against the real `shared` module with
`*TileRowsTest*` and `*AreaManifest*` (the second must be flagged). Docs: one line in
`docs/reference/verifying-a-task.md` and in the `wave` skill's planning step (the coordinator runs it when writing the
board, the critic reads its output). Out of scope: other runners (`unittest` checks already give a test count).
