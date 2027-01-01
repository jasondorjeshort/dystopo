# Wave 63

Updated: 2027-01-01, at commit 35d89e54f, by the wave 63 session (main session, second clone)
Summary: active; fixes seen on the phone, elevation call-outs, volume keys, the map data's age; planned and criticised, launching
Resume: the wave 63 section of `docs/TASKS.md`, `docs/reference/machines.md` (the second PC), the `wave` and `brief` skills; on this PC `out/w63/` of the second clone (gitignored: the premise checks, surveys, critic, `brief-common.md`)

## Now

- v0.1.62-alpha is published (2027-01-01) and wave 62 is closed. Still to come from D62: the base update (`task/hatchery-8ff857e`), which touches none of this wave's files.
- T634 is being written (branch `task/T634`; the critic comes after it). T625 and T638 launch when the PC's load gate passes. No emulator before the owner has answered about the screen recorder.

## Next

1. Launch by the board's order, two heavy lanes at most, `tools/pc-load.ps1 -Gate` before each.
2. T626a and T626b are core (the owner, 2026-12-31: "Both this wave is good."). The reserve T630b only when every core task is merged or in verification.
3. At each merge: cut what the task covers from its Later line (T637: T583a's second line; T631: the route steps; T627: T574).
4. The closing sweep, v0.1.63-alpha, the close.

## For the owner

- They want to update a screen recorder whose file the emulators hold: told when none runs, and asked before the first one boots.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- This wave's: `docs/findings/2026-12-31-the-start-is-slower-in-three-stages.md` (T641), `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md` (T638), `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md` (T630b).
- Carried: `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`, `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`.
