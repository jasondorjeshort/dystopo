# Waves

Updated: 2026-12-19, wave 58 closed and v0.1.58-alpha published, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: idle; the waves of the board, `docs/TASKS.md`; wave 58 closed 2026-12-19 (v0.1.58-alpha), no wave planned
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (its Later holds wave 58's follow-ups), the last closed wave's record `docs/tasks/wave-58.md`.

## Now

- **Wave 58 closed.** 33 tasks (T491 to T523), every one merged; record `docs/tasks/wave-58.md` (d6ff01b2), log entry 7cc05217. The second whole closing sweep `out\sweep-20261219-w58` (first clone) green, `features-sky` known-red on sky-agree alone; `tools/startup-judged.json` lastClose 58.
- **v0.1.58-alpha published** 2026-12-19 17:18 UTC (pre-release, read back). Draft check `out\sweep-20261219-draft58` green the same way; no phone connected. `hold/main` is lifted.
- **The base update merged** (133c1fb2, base line cafcf1fc): `docs/handoff/base-updates.md`.
- **RAM with the Hatchery session** (the owner, 2026-12-15): announce heavy launches to a running Hatchery session first; under 6 GB free, emulator steps pause. Its harness runs were going on 2026-12-19 afternoon.
- `emulator-5676` (AVD `dystopo35-us`, owner `lowheap-us` in its lock file) belongs to another session (the alpha 57 crash work); leave it.
- **The meter** reset 2026-12-17; about 11 at the close; next reset Dec 24 21:00 Denver.
- **Machine rules learnt in wave 58:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`; each clone's `worktree-remove.ps1` refuses the other clone's worktrees.

## Next

1. Plan wave 59 (the brainstorm offer and rest review were made 2026-12-19, 3701fb69 and 32b7b974; a peer session in the main checkout is drafting it, `out/w59/plan.md` there, from T524) (`wave` skill, Plan and launch). Due there: a ruling on the sky-agree known entry (`tools/sweep-known.json`, until wave 58; finding `2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom`); the board's Later (wave 58's follow-ups); the weather and winter waves the owner delayed on 2026-12-13.
2. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
3. Later: the SyntaxWarning at `tools/android-ui.py` about line 7655; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4).

## For the owner

- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
