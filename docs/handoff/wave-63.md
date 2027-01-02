# Wave 63

Updated: 2027-01-02, at commit b104b30e6, by the wave 63 session (main session, second clone)
Summary: active; 3 of 20 core tasks merged; T638 with its judge, T628 in a fix round, T639 being finished
Resume: the wave 63 section of `docs/TASKS.md`, `docs/reference/machines.md` (the second PC), the `wave` and `brief` skills; on this PC `out/w63/` of the second clone (gitignored: the briefs' common part, a stop file each for T628, T632a and T638, premise checks, surveys, critics)

## Now

- Resumed 2027-01-01 after the PC restart. One whole `check` at a time: two at once took over 70 min each and hit the 4200 s ceiling, one alone 16 min. `main` has no hold. The weekly meter read 17 (reset 2027-01-07). Run scripts, reports and run records: `out/w63/` (`run-Tnn*.ps1`, `report-Tnn.txt`, `Tnn-verify*/`).
- **Merged, 3 of 20 core:** T634 (ADR 0090, design only), T624, T625.
- **Half done** (the steps left are in each stop file; T628 and T638 are past theirs):
  - T628 (b71b79017): `check` green; its verification was red on the device twice over: `net-blink` (a 4 s outage gave no mark on the server) and `two-maps` (fetches behind the view in flight for 30 s at three places). Its implementer traces both.
  - T632a (b8df81b54): follows the height with the screen off, but took 12 to 25 % more processor time against the 5 % allowed; the mend is not measured on a device. Then the walk and the proof again, `check`.
  - T638 (ee71c3d00): verified green (`T638-verify2`; the whole `check` is of 6f388472b, tools only since); its judge reads. On MERGE: the merge sequence with `report-T638.txt`.
- **Coded, `check` green before T624 and T625 were merged, device steps left:**
  - T637 (9d259d6df): `areas-part.py --steps area-readers,route-pieces`, the frame `credit-part-download`.
  - T639 (eba19b827): `search-box` with `search-detail`, the frame `search-box-building`, `GET /debug/startup` on API 35; not a pass with coverage `looking` or `vector`.
  - T604 with T623 (ff175cf74): `sky-water` with `horizon-down`, the frames `sky-water-panorama-sea` and `sky-water-horizon-sea-down` (hairline seams), the seconds of `features-sky`. Water lost below the eye, at most about 0.2 px, is accepted.
  - T630a (79a44d478): `silent-server` red on an old build and green here (frame `silent-server-waiting`), `pieces-plan`, `pieces-waits`, the `works` leg on both.

## Next

1. T625's cleanup again: on 2027-01-01 its folder was held by a process that Windows does not name; the load watcher runs.
2. Two lanes: T628 and T639 run now; then T632a (its processor-time measurement needs a quiet PC), T637, T604, T630a; verify (runner, judge) and merge each.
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
