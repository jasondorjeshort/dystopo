# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, at commit 3b7467ea, by the main session in the main checkout
Resume: this file, `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.

## Now

- **Wave 56 is 1 of 7 merged and paused for a PC restart.** T468 merged (9db1706c, log f74eba9b); its branch, worktree and AVDs are cleaned. Then the emulator crashed at launch three times with the PC up 17 days (finding `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`, Addendum). The owner, 2026-12-07: "I'll restart soon." Nothing of the wave is running.
- Left, in series, one Gradle-using agent at a time on this PC: T472, T469, T471, then the store lane T444c, T443c, T443d. The v0.1.55 debug APK for T444c's downgrade run is built (`out/apk/`, gitignored). The allowance is about 15.5 points; the 7-day meter read 18% at launch (resets 2026-12-10); no 5-hour meter is shown.
- **Queued for later waves** (board section): T470, Settings as a screen (high); wildfire, smoke and weather, a first pass (medium-high). Plan-ready, after T470: stable peak names with the Fewer / Normal / More setting (`docs/ideas/2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md`).
- Live task branches: the older held `T402` and `T412` only.

## Next

1. After the restart, one Haiku chore: start the live viewer (`wave` skill, Resume step 3); boot one test emulator and stop it. If the boot crashes again, add that to the finding and ask the owner. Re-run `worktree-remove.ps1` on `dystopo-wt/T442` and `w55-gate`, then `branch -d task/T442`; the survey's scratch worktree `dystopo-wt/survey-label-stability` (branch `survey/label-stability`, never pushed, nothing to keep: `worktree-remove.ps1`; `git-guard` deletes only `task/*`, so the branch is the owner's to delete) [no-check: sibling folder]; the empty `dystopo-wt/T223` and the loose scratch files at `dystopo-wt/`'s top can go [no-check: sibling folders].
2. T472's implementer (Opus, `brief` skill; its line references re-read against `main` 2026-12-07, still hold), then a Sonnet verifier, the merge, then T469, T471, T444c, T443c, T443d the same way.
3. At T472's merge: update `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md`; ask the owner to retry the long bike route in their large area.
4. The closing sweep confirms T468's `features-sky` on device (its verifier lost the emulator; the implementer's run was green but for the known Flying spread).
5. Triage (the scan): an ADR prediction dated 2026-12-01 has no Outcome line.
6. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **Restart this PC**, then say "resume wave 56".
- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded.
- **44 idea Questions** (42 from the 2026-12-07 triage): `node .claude/hooks/queue-list.js ideas`, rows marked `question`; none blocks wave 56.
- **For the base: 10 kept here.** If the base's workshop does not sit beside this checkout, say "list this checkout" once.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 fixes its core).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (Addendum: crashes at launch before the restart).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`.
- `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md` (the stable naming rule; feeds the research idea's build Plan).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
