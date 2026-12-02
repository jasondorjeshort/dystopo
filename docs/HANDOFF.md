# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-02, at the commit that carries this file (v0.1.51-alpha published; wave 51's and wave 52's record moves to do), by the hotfix session (second clone), over the wave 52 session's text of the same day
Resume: this file, `docs/reference/machines.md` (its second-clone paragraph), the `wave` skill, the last closed wave's record
`docs/tasks/wave-50.md`, the board's Later in `docs/TASKS.md`. Two sessions share this file: the hotfix session (wave 51, T412 to T415, all merged) and the wave 52 session (T408, T409, T411; done but for its record).

## Now

- **v0.1.49-alpha is published** (a pre-release, 2026-12-01 07:40 UTC, read back from GitHub; tag on 3448a711, versionCode 2812): wave 52 for the owner's flight of 2026-12-02: T408 the Horizon view looking down while Flying, T409 the position moved ahead for the fix's age while Flying, T411 the closing sweep's two reds (the fix dot named, the look-down frame inside `rainier`). The log entry of 2026-12-01 has the sweep, its two counted reruns and the draft's checks. The hold on `main` is cleared and the hotfix session told.
- **v0.1.50-alpha is published** (a pre-release, 2026-12-01 22:40 UTC, read back from GitHub; tag on a9091365, versionCode 2840): T413 an area's elevation-only Update starts whatever an earlier run left and a budget refusal says why (net change counted, the owner's choice), T414 no download offer inside a full-detail area and a far search point's row, T415 the Horizon view and Panorama never blank while moving. Sweep green in one run, `-FromDraft` green; the log entry of 2026-12-01 has the figures. The hold on `main` is cleared and the wave 52 session told.
- **v0.1.51-alpha is published** (a pre-release, 2026-12-02 05:54 UTC, read back from GitHub; tag on 6a224857, versionCode 2862): T416 an Update tapped while the tiles are counted starts by itself, T417 a large direct area in parts each started by a tap (ADR 0074), T418 no notice over a map that draws and one line over a blank one, T419 towns and cities in the sky views (for the owner's flight of 2026-12-02). Sweep green in one run, `-FromDraft` green; the log entry of 2026-12-02 has the figures. The hold on `main` is cleared.
- **ADR 0073 (routes across areas, two layers) is accepted;** its five tasks are not yet on the board and take numbers from T421 (T416 to T420 are used; T420 is the roads-from-a-peak proposal, after the flight). The spike stays on `task/T412` d692937b.
- **The next release's `-Prev`:** `dystopo-wt/sweep-051/out/sweep-20261202-rel051` [no-check: a sibling folder] (a worktree of the first clone, at f918b51b). `sweep-050` is no longer `-Prev`.
- **Wave 51 is not closed yet** (Next 1). T402 is in wave 52 (branch `task/T402` at 5da321a5 kept).
- **On the PC:** no emulator of this session runs.

## Next

1. Close wave 51 (`wave` skill, Close): the cost reading, `docs/tasks/wave-51.md` [no-check: written at the close], follow-ups into Later (T405, T406, T407's lists in their log entries), ADR 0072's first prediction, the brainstorm offer. Four ADR predictions fall due 2026-12-01 (ADR 0043, 0048 twice, 0052).
2. Wave 52's close: the hotfix session moves waves 51 and 52 together now that v0.1.50 is out (one run of the recipe's script for 51 and 52; moving 52 alone failed the board's 300-line check, the board being 538 lines, and Later may need trimming); move wave 52 to `docs/tasks/wave-52.md` [no-check: written at the close] by the recipe (its follow-ups: T409's no fallback to the readout's speed and course, the fix-ahead step outside the default sweep; T408's first look-down sweep from downloaded areas on a phone unmeasured; T411's long press on the faint fix dot alone; and the plan's Later line: aircraft, lakes and glaciers below, course-up, a world elevation overview); the brainstorm offer. Its close reading is in the wave paragraph (meter 55; 4.5M fresh tokens). Chores: the local branches `task/T408`, `task/T409` in the first clone (`task/T411` is gone) refuse `-d` until its checkout's `main` catches up (never `-D`); worktrees `coord-w52` and, once it stops being `-Prev`, `sweep-w52`.
3. After the flight (2026-12-02): ask the owner for the diagnostic dump; its fix ages by provider say whether the lag is the receiver's or the fused provider's (the window-seat idea's open question), and how the look-down view and the moved dot behaved.
4. Fix the briefs' traps met at these releases (the release or sweep skill): a sweep needing the release key runs in a worktree of the clone holding it; `-EmuPort` is even within 5554-5682; a new worktree needs `local.properties` and `:tilebuild:installDist`; `-WaitForSlot` takes minutes as its value.
4a. The routing wave from ADR 0073 with ADR 0075 (a "Main roads only" detail; every holding listed in Offline maps is T421, launched 2026-12-02; T422 the fit to a picked track; T423 naming while recording and on Save): tasks from T424 (coarse builder mode; the roads rows and the B file; A per area and the end discs; joined search, card and navigation; the fitness line). T413's to T419's follow-ups (their log entries) go into Later at the close.
4b. T420 after the flight: the roads-from-a-peak proposal (main roads first), a critic, then an ADR.
5. Candidates from the board's Later, as the handoff at 9e0e3317 listed them (`git show 9e0e3317:docs/HANDOFF.md`).
6. Chores: remove worktrees `T405`, `T405-verify`, `T406`, `T406-verify`, `T407`, `T407-verify`, `T410`, `T412`, `T413`, `T414`, `T415` and their verify worktrees, `rel-047`, `rel-048`, `rel-048t`, `rel-050`, `rel-051`, `sweep-048`, `sweep-050`, `T416` to `T419` and their verify worktrees once nothing points at them, and `t418-rebase-tmp` with `dystopo-wt\T418-rebase` in the first clone; the AVD `dystopo35-draft051` if it remains (keep `sweep-051` while it is `-Prev`; `sweep-048k` and `sweep-w51` [no-check: sibling folders] belong to the first clone); delete the merged task branches; `inv-viewpoint` needs `-DiscardChanges`; the AVD `dystopo35-T406v` was left by its sweep.

## Waiting on user

- **v0.1.48-alpha on your phone:** offered by the app's own check. Search in your areas should answer again (a very large area may say "Larger places only"); an Update in progress reads "Updating" or "Update queued"; the large area's Update fetches only elevation; lowering detail works offline. Tell me what you see; the phone-scale index was not reproduced on emulators.
- **v0.1.50-alpha on your phone:** the Horizon view and Panorama should hold steady while driving or flying; the small area's Update should start (or say why not); the large Less-detail area's Update should fetch only elevation. Tell me what you see.
- **v0.1.51-alpha on your phone:** towns and cities in the Horizon view and Panorama (from the air, peaks get first claim on space, so a small village can be named over a bigger town); a large area offers its parts one tap each; Update tapped while counting starts by itself; the no-map notice only over a blank map. Tell me what you see.
- **Before Wednesday's flight, v0.1.49-alpha or later:** download areas along your route (medium detail is enough): in the air without Wi-Fi the look-down view has land and peak names only inside downloaded areas. Pick Flying in the readout so the view turns over and the dot moves ahead. After the flight, a diagnostic report (Settings, Report a problem) carries the GPS fix ages.
- **Your phones:** reconnect wireless adb when you next need them checked.
- **Earlier items** (wave 49's and 48's screens for your eye, the flight recordings, ADR 0067's step two, the six `For the base: ` ideas for Hatchery): as `git show 9e0e3317:docs/HANDOFF.md` lists them.

## Open findings

- As listed at 9e0e3317 (`git show 9e0e3317:docs/HANDOFF.md`): the summit viewshed finding of 2026-11-29, the two of 2026-11-27, the background index walk of 2026-11-25 (its Next 2), and the older open findings there.
