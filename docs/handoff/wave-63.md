# Wave 63

Updated: 2027-01-01, at commit 7a7a0a067, by the wave 63 session (main session, second clone)
Summary: active; fixes seen on the phone, elevation call-outs, volume keys, map age; T634 and T624 merged, seven branches built
Resume: the wave 63 section of `docs/TASKS.md`, `docs/reference/machines.md` (the second PC), the `wave` and `brief` skills; on this PC `out/w63/` of the second clone (gitignored: `brief-common.md`, premise checks, surveys, both critics)

## Now

- `main` is this wave's (no hold); T634 (ADR 0090, design only) and T624 are merged. The weekly meter read 14 at 11:50. The PC's memory is the limit: two heavy lanes at most, and the gate read "hold" most of the morning.
- The PC restarted without a shutdown at 12:18 on 2027-01-01 (cause unknown: no blue screen, 13 GB free and the processor at 95 to 99 % for four minutes before); no commit was lost.
- **Agents at work when this was written:** T625 (8b6ace2f1: verified but for `edit-sizes`, where circle `flat` read 0 tiles fetched of 1,060; its writer looks for the cause), T632a (4cd6e01da, its device proof and two recordings).
- **Coded and pushed, `check` green, device steps left** (none verified; each needs a rebase as the others merge, since most touch `tools/areas-part.py` or `tools/sweep.ps1`):
  - T638 (ce2d7e4a1): `area-readers` and its neighbour, `picks.looks`, its finding set to resolved, the measured seconds in `tools/sweep.ps1`.
  - T637 (9d259d6df): `areas-part.py --steps area-readers,route-pieces`, the frame `credit-part-download`.
  - T639 (eba19b827): `search-box` with `search-detail`, the frame `search-box-building`, `GET /debug/startup` on API 35; the step must not pass with coverage `looking` or `vector`.
  - T604 with T623 (ff175cf74): `sky-water` with `horizon-down`, the frames `sky-water-panorama-sea` and `sky-water-horizon-sea-down` looked at for hairline seams, the seconds of `features-sky`. Water still lost below the eye is at most about 0.2 px: accepted.
  - T630a (79a44d478): `silent-server` red on an old build and green here (frame `silent-server-waiting`), `pieces-plan`, `pieces-waits`, the `works` leg on both.
- Task worktrees are registered to the main checkout: a cleanup runs `tools\worktree-remove.ps1` and `git branch -d` from there, not from the second clone.

## Next

1. T625 first: verify (runner, judge), merge, log, clean up. Then launch T628, after it T626a and T629.
2. Resume or relaunch the device steps in the order above as the gate allows (`-CostGB 9` for an emulator, 11 for a `check`); verify and merge each.
3. The rest in the board's launch order. T644 finds its cause before it mends anything; T643 is dropped second if the wave runs long; T630b only when every core task is merged or in verification.
4. At each merge cut what the task covers from its Later line (T637: T583a's second line; T639: the `UnsupportedOperationException` lines of T573c and T571; T631: the route steps; T627: T574).
5. The closing sweep, v0.1.63-alpha, the close; then a triage with the scan (predictions are due since 2026-12-01).

## For the owner

- No server changes in this wave (the owner, 2027-01-01); T608 waits for a later one. Wave 64's section on the board is kept by the session of the owner's reports.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- This wave's: `docs/findings/2026-12-31-the-start-is-slower-in-three-stages.md` (T641), `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md` (T638), `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md` (T630b).
- Carried: `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`, `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`.
