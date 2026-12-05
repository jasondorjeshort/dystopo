# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, at the commit that carries this file (wave 54 closed, v0.1.54-alpha published), by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55 is the open wave), the last closed wave's record `docs/tasks/wave-54.md`, the log entry of 2026-12-05 in `docs/PLANNING.md`.

## Now

- **Wave 54 is closed and v0.1.54-alpha is published** (2026-12-05 14:19 UTC, a pre-release, read back; tag on 0860fe64): long drives on B, Main roads only, search in the map viewed earlier, with wave 55's first half. The first PC's coordinator session died after T448's merge; the close ran on the second PC. Its sweep was red only on machine, test and cache causes; `features-sky`'s `peaks-tiles` and `sky-agree` shipped red, filed as known on the owner's word (log entry of 2026-12-05). **The hold on `main` is cleared.**
- **Wave 55 is next, coordinated from the main checkout on the second PC** (its own session; the owner starts it). `origin/task/T450` (e66f09cf) and `origin/task/T446b` (419944db) were held, each with a verifier's MERGE, until wave 54's tag: the tag is out, so each goes through the merge sequence now; their reports are in that checkout's `out/wave55-reports/` [no-check: gitignored].
- This clone (`dystopo 2`, the second PC's account) was set up 2026-12-05: hooks path, long paths, diff3, `local.properties`; no `devtool.local.json`, as on the rest of this PC. Its folder name has a space, where `machines.md` names the first PC's `dystopo-2`.
- The second PC's main checkout is at 0860fe64 (the tag); its `cache/3dep13/n37w113` was deleted (stale, the owner's word). It holds the sweep folders `out/sweep-20261204-w54` (with `-rerunA`, `-rerunB`, `-rerunC`) and `out/sweep-20261205-draft-0154` [no-check: gitignored]: the next release's `-Prev` on this PC.

## Next

1. Wave 55 (its session): merge T450 and T446b by the merge sequence; re-plan the second half (T443b and on) with a critic; take the closing sweep's findings as the wave's sweep task (the board's Later line "Wave 54's closing sweep").
2. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, 0048 twice, 0052).
3. Update from the base: a Haiku chore runs `git fetch hatchery` and reports the log from ADR 0038's base line (the close's step 7, not run this time).
4. A chore: `docs/reference/android-horizon-view.md` is over the 300-line cap without a `[length:]` marker (`--cap-check` fails on it).
5. On the first PC, when the owner is back there: the chores of the previous handoff (`git show d0d3487a:docs/HANDOFF.md`, Next 6): worktree removals, merged branches, leftover AVDs, `inv-viewpoint` (ask the owner first); and read wave 54's per-task costs with `tools/agent-cost.py` there, into `docs/tasks/wave-54.md`.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas (the card's Get for the roads, the dashed stretch), Main roads only in the picker, search in a place you browsed but never downloaded. Tell me what you see.
- **Whether the second PC runs closing sweeps** (its startup can't meet the first PC's budget; finding `2026-12-05-closing-sweep-on-the-second-pc.md`).
- Still open: the letter to the public tile host; the flight's diagnostic report; what you saw of v0.1.48 to v0.1.53 on the phone; reconnect wireless adb when phones need checking.

## Open findings

- New 2026-12-05: `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`, `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`, `docs/findings/2026-12-05-range-cache-kept-pre-republish-blocks-after-t269.md`.
- The rest: the `open` rows of `docs/findings/README.md`; the cold-start updater finding (2026-12-02) is fixed by T440 and waits to be resolved.
