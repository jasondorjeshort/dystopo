# Waves

Updated: 2026-12-10, after the wave 57 research and triage, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 shaped, entries after the reset
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Queued for later waves, the carried map-data section, Later), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha and the long bike route on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 56 is closed:** 7 of 7 merged; v0.1.56-alpha published 2026-12-10 07:03 UTC (tag on 1c542dc3; log entry and README in e2a3540d; record `docs/tasks/wave-56.md`, its follow-ups lifted into Later in 4935d679). The closing sweep `out/sweep-20261209-w56` was red in `device-tour` (timing), `features-sky` (the known sky-agree spread) and `diff` (`-First` missed a renumbered frame): the owner ruled all three by hand and released. The draft check (`-FromDraft`) was green but for the known sky-agree. No hold on `main`; no task branches but the held `T402` and `T412`.
- **The owner's phone, 2026-12-10, over wireless adb** (address from the phone's screen, never written): a long bike route failed because the area's route network builds on the first route request, with no notification and no progress (1,179 s on the phone, ran on off screen; ADR 0071 broken by T472). Board: a high wave 57 entry (build under the download's notification) and a tentative one (the route screen too full); ideas filed the same night: the pressure sensor's clock 21.5 min behind, bike routes shut out of trunk roads (survey later, the owner's word), the card naming the avoided road, a home for Check my GPS (question), what a release build is doing, the build sized to the memory there is.
- **Lighter verification, on the owner's leave (2026-12-09):** the draft check by one Haiku agent with a single background wait took 83.9k fresh tokens against 137k and 204k for the Sonnet checks before it. The owner holds verification overkill; the board's undecided wave 57 entry (Queued for later waves) carries the three changes and the sweep-mechanics complaint; research it before planning wave 57. `tools/sweep.ps1` already has a `-Known` parameter: read it first.
- Meter: the 7-day read 95 at the close against the hold of 97 (resets 2026-12-10, 21:00 Denver), mostly other projects' agents; no 5-hour meter shown. Wave 56 cost 12.3M fresh tokens, 1.75M a task (the per-task figure assumes 1.26M; revise at the next close with two readings). Account: the owner's, the second PC.
- Every wave 56 worktree, branch and AVD is cleaned (`avdmanager` is not on PATH here: `~\Android\sdk\cmdline-tools\latest\bin`, with `ANDROID_AVD_HOME` set to `~\Android\avd`). The base has no commits past ADR 0038's base line. The live viewer is wanted on 8765 (`out/coordinator-pids.txt`).

## Next

1. After the 7-day reset (2026-12-10, 21:00 Denver): write wave 57 as numbered entries from the board's "Wave 57's shape" paragraph (the owner's choice), a Fable critic, then launch; the Panorama camera proposal in parallel. The research it rests on is in this PC's `out/research-w57/` (`routebuild-1.md`, `verify-1.md`; untracked, regenerable): read both before writing the entries. The subagent cache stopgap is set in `.claude/settings.local.json` (new sessions only).
2. Triage done 2026-12-10 (13 ideas blocked, `daad5a31`); the 2026-12-01 predictions already had scan files. Four new idea Questions wait for the owner (slope window, live-world routing, bike weights, Check my GPS) plus S Pen's.
3. The a11y baseline's 15 gone entries: a prune (T443d's follow-up in Later).
4. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening (Settings › Data and storage, two new rows), the long bike route in your large area (T472), the volume-key zoom (Settings › Map options, off by default). Still open from v0.1.55: an interrupted area download resumes with nothing fetched twice; v0.1.54's Main roads only; search in a place browsed but not downloaded.
- **Strings to adjust:** T471's and T443d's, in their log entries (2026-12-08 and 2026-12-09).
- **44 idea Questions**: `node .claude/hooks/queue-list.js ideas`, rows marked `question`.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 57's close reads `startup` red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 built its core; the background CPU items stay open).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red at three closes now).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`, `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md`, `docs/findings/2026-11-08-airport-gate-walking-routing.md`; the rest: `node .claude/hooks/queue-list.js findings --status open`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
