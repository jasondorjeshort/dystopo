# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, at the commit that carries this file (a chore session on the second PC's main checkout, after the update from Hatchery to 173bf9c), by the main session
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55 is the open wave), the last closed wave's record `docs/tasks/wave-54.md`, the log entry of 2026-12-05 in `docs/PLANNING.md`.

## Now

- **Wave 54 is closed and v0.1.54-alpha is published** (2026-12-05 14:19 UTC, a pre-release, read back; tag on 0860fe64): long drives on B, Main roads only, search in the map viewed earlier, with wave 55's first half. The first PC's coordinator session died after T448's merge; the close ran on the second PC. Its sweep was red only on machine, test and cache causes; `features-sky`'s `peaks-tiles` and `sky-agree` shipped red, filed as known on the owner's word (log entry of 2026-12-05). **The hold on `main` is cleared.**
- **Wave 55 is next, coordinated from the main checkout on the second PC** (its session is open; the meter read 6% of the week on 2026-12-04). First half merged (T452, T442, T451, T443, T444, T446, T446c, T447), and T450 (12c29e1b, by another session). `origin/task/T446b` (419944db) was held with a verifier's MERGE until wave 54's tag: it goes through the merge sequence now, by a verifier round that rebases it first (it touches one line each of `PacksRoutes.kt` and `OnlineRoutes.kt`, which wave 54's T434 also changed); its report is in that checkout's `out/wave55-reports/` [no-check: gitignored]. The worktrees `dystopo-wt/T450` (merged), `T446b` and the stuck `T442` (merged; an unnamed process holds the folder) remain.
- This clone (`dystopo 2`, the second PC's account) was set up 2026-12-05: hooks path, long paths, diff3, `local.properties`; no `devtool.local.json`, as on the rest of this PC. Its folder name has a space, where `machines.md` names the first PC's `dystopo-2`.
- The second PC's main checkout is at 6b9b61a1 (fast-forwarded 2026-12-05); its `cache/3dep13/n37w113` was deleted (stale, the owner's word). It holds the sweep folders `out/sweep-20261204-w54` (with `-rerunA`, `-rerunB`, `-rerunC`) and `out/sweep-20261205-draft-0154` [no-check: gitignored]: the next release's `-Prev` on this PC.

## Next

1. Wave 55 (its session): merge T446b by the merge sequence; re-plan the second half (T443b and on) with a critic; take the closing sweep's findings as the wave's sweep task (the board's Later line "Wave 54's closing sweep").
2. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, 0048 twice, 0052).
3. Done 2026-12-05: the update from the base to 173bf9c (d6f3ab02; this PC's clone now has the `hatchery` remote); the board's 300-line check still refuses (ADR 0050, Amendment 2026-12-05).
4. For the triage: the context trim's two open review points (6338df01; the Wi-Fi and units rules now load only on Android paths; hub and spoke only in the `wave` skill). `origin/task/T402` (unfinished laned-sweep docs) and `T412` (Proposal 0073, ready for its ADR) are unmerged: decide each. The merged branches are deleted and the horizon doc carries its length marker.
5. On the first PC, when the owner is back there: the chores of the previous handoff (`git show d0d3487a:docs/HANDOFF.md`, Next 6): worktree removals, merged branches, leftover AVDs, `inv-viewpoint` (ask the owner first); and read wave 54's per-task costs with `tools/agent-cost.py` there, into `docs/tasks/wave-54.md`.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas (the card's Get for the roads, the dashed stretch), Main roads only in the picker, search in a place you browsed but never downloaded. Tell me what you see.
- **Whether the second PC runs closing sweeps** (its startup can't meet the first PC's budget; finding `2026-12-05-closing-sweep-on-the-second-pc.md`).
- Still open: the letter to the public tile host; the flight's diagnostic report; what you saw of v0.1.48 to v0.1.53 on the phone; reconnect wireless adb when phones need checking.

## Open findings

- New 2026-12-05: `docs/findings/2026-11-08-airport-gate-walking-routing.md` (research, open: which of its options to build), `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`, `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`, `docs/findings/2026-12-05-range-cache-kept-pre-republish-blocks-after-t269.md`.
- The rest: the `open` rows of `docs/findings/README.md`; the cold-start updater finding (2026-12-02) is fixed by T440 and waits to be resolved.
