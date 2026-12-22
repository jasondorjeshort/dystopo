# Wave 60

Updated: 2026-12-22, at commit 9615ddf4, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 20 merged; T534 and T557 in work, then the close
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, wave 60 in `docs/TASKS.md`, ADR 0085 as amended, ADR 0088, the last closed wave's record `docs/tasks/wave-59.md`

## Now

- **T534**: 5c9279ab is pushed (part 2). Part 1 is written in its local worktree and building: the owner chose on 2026-12-22 an empty view on opening until the land swept for this place is ready ("A."); coming back to the app and "Back to here" count as opening (the coordinator's reading of it, told to the owner); old land from the air is held to its documented 50 km and 2 minutes. Owed: its tests, `check`, device steps and push.
- **T557**: launched 2026-12-22 (Opus implementer); its text holds T556's, T541's and T554's judges' notes.
- Runs queue behind the second checkout's `out/w60/scratch/gated-verify.ps1` [no-check: gitignored out/]; each task's inputs, output (`<id>-verify*`) and the agents launched (`agent-ids.txt`) lie beside it. No duplicate of a run still under way.

## Next

1. T534: on its push a runner with `-Steps sky-first-second,view-height,view-marker` and a judge, then the merge sequence. Wave 61's T569 waits for it.
2. T557: on its push a runner (the `update` part's `survived`, twice) and a judge, then the merge sequence.
3. Follow-ups that touch the app's areas, online, packs or routing packages stay on the board for wave 61 (`docs/handoff/map-downloads.md`).
4. Close: the whole closing sweep by the `sweep` skill (it covers T533 with T542, merged but never run together, and T530's features-sky), suspects for its reds, ADR 0088's two figures in the log, then the alpha. Its notes carry the phone tests `docs/operator/2026-12-21-test-routes-rebuilt-after-an-upgrade.md` and `docs/operator/2026-12-19-test-panning-far-from-a-pack.md`, and quote `skippedSteps`.
5. At the close, file: the Flights page in `tools/android-a11y.py` and the "daily limit" text (T530); `peaks-online` red once with a warm cache (T535); the SyntaxWarning in `tools/android-ui.py` near line 7655; T561's timing on an idle PC and its carry-back, with T562's hook cases (AM08, AM13, AM14); the `wave` skill's length.
6. Triage (the scan): three ADR predictions dated 2026-12-01 have no Outcome; ADR 0064's last one is due an outcome and a pointer to 0083; four untriaged ideas of 9ec13bcf.
7. Chore: stale `origin/task/T402` and `T412`; the worktree `dystopo-wt/T502-verify` [no-check: worktree folder outside the repo].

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
