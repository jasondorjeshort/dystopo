# Wave 63

Updated: 2027-01-01, at commit d8d35778e, by the wave 63 session (main session, second clone)
Summary: active; stopped for a PC restart; T634, T624, T625 merged, seven branches pushed and unfinished
Resume: the wave 63 section of `docs/TASKS.md`, `docs/reference/machines.md` (the second PC), the `wave` and `brief` skills; on this PC `out/w63/` of the second clone (gitignored: the briefs' common part, a stop file each for T628, T632a and T638, premise checks, surveys, critics)

## Now

- Stopped on the owner's word for a PC restart. No agent, emulator or build of this wave runs; every task branch equals the remote, every worktree is clean, `main` has no hold. The weekly meter read 17 (reset 2027-01-07). Two heavy lanes at most; the load gate held most of the day. The PC also restarted by itself at 12:18 (cause unknown, not memory).
- **Merged, 3 of 20 core:** T634 (ADR 0090, design only), T624, T625.
- **Half done** (the full list of steps left is in each stop file):
  - T628 (0c5494309): written, never compiled. Left: red, then green tests, `net-blink`, the T368 step, `check`. It copies T630a's `FaultyServer`: one copy at the merge.
  - T632a (b8df81b54): follows the height with the screen off, but took 12 to 25 % more processor time against the 5 % allowed; the mend is not measured on a device. Then the walk and the proof again, `check`.
  - T638 (b4b530776, `main` merged in). Left: `area-readers` with `route-pieces` and its red, `picks.looks`, the step's seconds, its finding to resolved, `check`.
- **Coded, `check` green before T624 and T625 were merged, device steps left:**
  - T637 (9d259d6df): `areas-part.py --steps area-readers,route-pieces`, the frame `credit-part-download`.
  - T639 (eba19b827): `search-box` with `search-detail`, the frame `search-box-building`, `GET /debug/startup` on API 35; not a pass with coverage `looking` or `vector`.
  - T604 with T623 (ff175cf74): `sky-water` with `horizon-down`, the frames `sky-water-panorama-sea` and `sky-water-horizon-sea-down` (hairline seams), the seconds of `features-sky`. Water lost below the eye, at most about 0.2 px, is accepted.
  - T630a (79a44d478): `silent-server` red on an old build and green here (frame `silent-server-waiting`), `pieces-plan`, `pieces-waits`, the `works` leg on both.

## Next

1. Haiku chores: start the load watcher again (`docs/reference/pc-load.md`); finish T625's cleanup from the main checkout (its folder was held by an unnamed process): `tools\worktree-remove.ps1`, the remote branch, `git branch -d`.
2. Two lanes, a fresh Opus implementer each, in the task's own worktree with its stop file: T628 first (T626a and T629 wait for it) and T638, then T632a, T639, T637, T604, T630a; verify (runner, judge) and merge each.
3. The rest in the board's launch order. T644 finds its cause before it mends anything; T643 is dropped second if the wave runs long; T630b only when every core task is merged or in verification.
4. At each merge cut what the task covers from its Later line (T637: T583a's second line; T639: the `UnsupportedOperationException` lines of T573c and T571; T631: the route steps; T627: T574).
5. The closing sweep, v0.1.63-alpha, the close; then a triage (the scan: predictions are due since 2026-12-01).

## For the owner

- No server changes in this wave (the owner, 2027-01-01); T608 waits for a later one. Wave 64's section on the board is kept by the session of the owner's reports.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- This wave's: `docs/findings/2026-12-31-the-start-is-slower-in-three-stages.md` (T641), `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md` (T638), `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md` (T630b).
- Carried: `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`, `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`.
