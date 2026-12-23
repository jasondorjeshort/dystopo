# Wave 60

Updated: 2026-12-22, at commit 94e0d52c, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; all merged (22 of its own and wave 61's T563 and T592); the closing sweep, then v0.1.60-alpha
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, wave 60 in `docs/TASKS.md`, ADR 0085 as amended, ADR 0088, the last closed wave's record `docs/tasks/wave-59.md`

## Now

- **The closing sweep** `out/sweep-20261222-w60` [no-check: gitignored out/] of the main checkout, under the hold on `main` (`hold/main`; the setter clears it once the summary is read or the release is out).
- **Wave 61's session** merges no more app code until `v0.1.60-alpha` is on the remote; it is told before the hold on `main` and keeps the PC clear during the sweep. T563 (ae68b690) and T592 (b46bc3aa) are in this release. Suspects: T563's `TileCover.kt` if an area download or tile count goes red; T592's `ReplaceFile.kt`, `PackDownloader.save` and `PackManager.importFiles` if `first-run`, `upgrade`, `open-with` or a step that seeds or removes an area does. No `check` has run on T592 together with T563 and T534: the sweep's is the first. T592's release note: "Importing or updating a map you already have no longer risks losing the old one if the phone stops or the save fails partway."
- Runs queue behind the second checkout's `out/w60/scratch/gated-verify.ps1` [no-check: gitignored out/]; each task's inputs, output (`<id>-verify*`) and the agents launched (`agent-ids.txt`) lie beside it. No duplicate of a run still under way.

## Next

1. Read the sweep's summary. `upgrade` and `update` must show `survived` green, release-signed (T557 was verified on debug-key builds only). A red: its suspects first (the `sweep` skill, ADR 0088).
2. Follow-ups that touch the app's areas, online, packs or routing packages stay on the board for wave 61 (`docs/handoff/map-downloads.md`).
3. Close: the sweep runs from the main checkout (it holds the signing files; its tree clean and at origin's head); it covers T533 with T542, merged but never run together, and T530's features-sky; suspects for its reds, ADR 0088's two figures in the log, then the alpha. Its notes carry the phone tests `docs/operator/2026-12-21-test-routes-rebuilt-after-an-upgrade.md` and `docs/operator/2026-12-19-test-panning-far-from-a-pack.md`, and quote `skippedSteps`.
4. At the close, file: the Flights page in `tools/android-a11y.py` and the "daily limit" text (T530); `peaks-online` red once with a warm cache (T535); the SyntaxWarning in `tools/android-ui.py` near line 7655; T561's timing on an idle PC and its carry-back, with T562's hook cases (AM08, AM13, AM14); the `wave` skill's length; T534's follow-ups 2 to 4 (its Status; the first is settled: left as it is, the owner, 2026-12-22).
5. Triage (the scan): three ADR predictions dated 2026-12-01 have no Outcome; ADR 0064's last one is due an outcome and a pointer to 0083; four untriaged ideas of 9ec13bcf.
6. `origin/task/T402` (the laned sweep, unfinished) and `T412` (proposal 0073 and its spike) are not merged: keep or delete is the owner's. Chore: the worktree `dystopo-wt/T502-verify` [no-check: worktree folder outside the repo].

## Standing

- The next wave is the map download design (`docs/handoff/map-downloads.md`, another session, which also pushes `main`): P3a and P3b are not launched from here. T559 is that session's too (`docs/handoff/t559.md`).
- Load: every build or boot passes `tools/pc-load.ps1 -Gate`; two heavy lanes at most, no third while free memory is under 17 GB. Implementers waited two hours for a `check` on 2026-12-22, so launch few at once.
- A worktree is removed with the `tools/worktree-remove.ps1` of the checkout that made it (`git -C <worktree> rev-parse --git-common-dir`); exit 4 clears by itself, retry later.
- Meter 57% of the week; reset Dec 24 21:00 Denver. The weather and winter waves stay delayed (the owner, 2026-12-13).

## Open findings

- `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`: T557 closes its Next.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`: the phone test.
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`: a workaround each, no task.
