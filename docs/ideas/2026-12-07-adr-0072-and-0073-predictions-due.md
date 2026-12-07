---
date: 2026-12-07
kind: chore
---

# ADR 0072's wave 51 prediction is due and missed, and ADR 0073's task 1 prediction has its Outcome only in the log

The triage scan of 2026-12-07 found two predictions with triggers met and no Outcome on their lines.

ADR 0072 (`docs/design/decisions/0072-the-kept-folder-is-a-one-way-gpx-mirror.md`, "Predictions", first line): "check when the next wave closes:
the write through a temporary document is built and no report of a cut-off file exists", checked at wave
51's close (the owner, 2026-11-29). Wave 51 closed and so have waves 52 to 55. Evidence read: missed on
the first clause. `docs/tasks/wave-49.md` (T380's Status) lists "a write through a temporary document
renamed into place" as a follow-up, no later task on the board or in `docs/tasks/` builds it, and
`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracks/KeptFolder.kt` still writes the
kept file with `openOutputStream(doc, "wt")` (the only `.tmp` rename there is the ledger's own file). No
report of a cut-off file was found in `docs/findings/` or `docs/ideas/`.

ADR 0073 (`docs/design/decisions/0073-routes-in-tile-areas-two-layers.md` line 99): "check when task 1 merges: on an API 35 emulator the
US z7 B builds under the coarse guard in under 30 s". T433 merged 2026-12-03 and the dated log in
`docs/PLANNING.md` already records "Prediction checked: the US z7 B builds in 4.5 s on an API 35 emulator
(the builder's jar under `dalvikvm64` over the same tiles) against the 30 s limit; passes in 112 MiB", but
the ADR line carries no Outcome. Held.

Plan: a Sonnet-class chore, read-only on code. Deliverables: for ADR 0073 line 99, an Outcome (T433,
2026-12-03): held, 4.5 s against 30 s, 112 MiB, copied from the log; for ADR 0072, an Outcome dated
2026-12-07: missed on the temporary document (not built, a follow-up of T380 never taken; no cut-off report
either), plus a finding recording that the follow-up was never put on the board and a one-line question to
the coordinator whether to queue it, since a kill in mid-write can leave a cut-off GPX until the next
pass. Out of scope: code changes.
