# Wave 63

Updated: 2027-01-01, at commit b3bad7a4e, by the wave 63 session (main session, second clone)
Summary: active; fixes seen on the phone, elevation call-outs, volume keys, the map data's age; first branches built
Resume: the wave 63 section of `docs/TASKS.md`, `docs/reference/machines.md` (the second PC), the `wave` and `brief` skills; on this PC `out/w63/` of the second clone (gitignored: the premise checks, surveys, critic, `brief-common.md`)

## Now

- Wave 62 is closed and its base update is in; `main` is this wave's.
- Coded, pushed, `check` green, device steps still to run, then verification: `task/T604` (with T623), `task/T625`, `task/T630a`, `task/T637`, `task/T638`, `task/T639`. Each agent's report lists its device steps.
- In work: T624, T632a.
- T634: proposal 0090 is reviewed twice (`task/T634`) and waits for the owner's answer to its question 1 (how an area placed around a point is shared); then the ADR.
- T628, then T626a, start once T625 is merged.

## Next

1. Launch by the board's order, two heavy lanes at most, `tools/pc-load.ps1 -Gate` before each.
2. T626a and T626b are core (the owner, 2026-12-31: "Both this wave is good."). The reserve T630b only when every core task is merged or in verification.
3. Added by the owner on 2027-01-01 and read by a second critic: T642 (a row that stands at 99%) and T643 (Continue in a notification) after T625, T628, T627, T626a and T626b; T644 (the map that goes blank) after T628, T638, T629 and T630a. The critic's table of causes: `out/w63/critic-t642-644.md` of the second clone. T644b is in wave 64, whose section the session of the owner's reports keeps.
4. At each merge: cut what the task covers from its Later line (T637: T583a's second line; T631: the route steps; T627: T574).
5. The closing sweep, v0.1.63-alpha, the close.

## For the owner

- Asked, no answer yet: T634's question 1, and whether T608 joins this wave.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- This wave's: `docs/findings/2026-12-31-the-start-is-slower-in-three-stages.md` (T641), `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md` (T638), `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md` (T630b).
- Carried: `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`, `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`.
