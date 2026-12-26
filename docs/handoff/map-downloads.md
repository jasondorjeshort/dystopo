# Map downloads

Updated: 2026-12-26 13:35, at commit 7cc179bf, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- 30 of 48 tasks are merged (T568 and T578c the last, 5382f14a); each one's **Status:** line on the board is the record. No release between T573a's commits 6b and 7.
- **The chain**, one merge from `task/T573c` (each branch cut from the one before; holds `main` and T574's 7e2e7b23): T572a, T572b, T573a (241f9413), T573b, T573c. Device turns of T572a, T572b and T573a done, no tile lost. Review 5: T573b (6ab0d6d8) MERGE, T573c MERGE WITH NOTES, mended and accepted at f01f7fd2; its first device turn is over (15:00 on 2026-12-26, no tile lost): `unfinished`, `asks` and `countries` green, half of `grant` and half of `parts-older` red by an app fault older than the wave (v0.1.60 has it): an area's id is made from coordinates at 6 decimals and stored at 7, so a drawn or round area can get another id after a restart, and Continue then downloads a twin. The mend is ec503536, head e9e736b3 on `task/T573c`, read and accepted, CI green (T575 merges it, then T576; T583a once T578d has a head that holds); then a short second turn for those two halves. Known from `asks`: a trip's end or a Remove beside another area leaves tiles nobody asks for; T576 mends it.
- T572d (ab9152d9): first turn over 11:47 on 2026-12-26, heights and `sky-agree` green; a faint light seam in the shade past a map's box comes and goes, cause being read; its timed block is still to run.
- T574 (8146cfbb): ready; its device turn runs on T573c's mended APK.
- T578d (263724b5): **does not merge**; its second turn (2026-12-26, 15:01 to 16:25) crashed the app, out of memory (557 of 576 MB) in its own search back from a drive's end with 421 pieces on the phone; `joined` red (the drive with every piece there is 6 % dearer than the one found with holes); `airport`'s first figures came from the PC's server; repeated with none, the phone alone plans it right (129 km, 38 s with every piece, 40 to 49 s with holes). `inside` and `shade` green. Decided from `T578d/plan-3.md` (scratchpad): the search back goes out, to T578e (new on the board, not needed for the block alpha); the joins of mixed zooms, "No route yet." and the kept route stay; a memory guard comes in, which `main` needs too (it takes about 400 MB for the same drive). Then a replay against `main`, a review and a third turn. T583a holds 263724b5, so it waits for the mended head.
- T575 (7be3d1f4, on the chain at e9e736b3): reviewed twice, notes mended, CI green, accepted; its device step runs in one turn with T576's, on T576's APK. T576 (e3fda810, on T575): built, CI green, review 1 FIX, being mended (an older area that the mover has finished must count with its whole cells in `outgrown`, or a Remove, a trip's end or T575's edit beside it takes tiles only it holds: **T575 does not reach `main` without that line**); then it merges T573c's and T575's heads. A Remove and a trip's end now free what no area asks for. It also mends the mark `blocksOnly`, which a new area hardly ever gets (it asks for loose tiles in whole cells, where map views leave some), by a stored key `madeInBlocks` for areas first made by this version : ship it in the same release as the chain. T583a (20f9a77f, on the chain, T578d's 263724b5 in): reviewed twice, MERGE WITH NOTES, CI green. For `server-pieces`, the closing sweep's server must run without `--no-build-graphs` and on a devtool built after T582 (the main checkout's install of 2026-12-22 is older), or the step is skipped. All three take T573c's next head; their device steps (`edit-shape`, `list-states` with `asks`, `server-pieces`) and a11y screens wait.

## Next

1. The one emulator, in this order: T572d's second turn (since 16:34 on 2026-12-26: 20 map swaps on each build for the seam, then the timed block; about 65 min); T573c's third turn (about 8 min: `grant`'s tiles half, where the country's roads came before the area's own tiles while the tile mover held the area: a race since T573b, being mended in `Reconciler.choose`, and `parts-older`'s moved half after a step mend; the id mend itself is proved on v0.1.60's row); T574 (about 2 h 20, on T573c's newest APK); then T578d again after its mend, and `edit-shape`, `list-states` with `asks`, `server-pieces`. APKs by `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
2. T572d and T578d merge by themselves, each after its turn. `tools/areas-part.py` conflicts between T578d and the chain (two steps side by side: keep both).
3. The chain and T574: one merge, after a sweep with `areas`, `features`, `upgrade`, `network`, `two-maps`. T572d and T572a conflict in `docs/reference/android-online.md`; T574 with T580 and T578b in `android-app.md` ("Search inside an area kept as tiles": keep their text and T574's first sentence).
4. T583a, T575, T576 and the lost place at an area's edge (T580's Status line), then the block alpha. Before it, in a release build: the cold start of an edge tile (T600: about 430 ms in debug) and the listing of 5,000 blocks at a start (1.8 s in debug, limit 0.7); both `blocks-move` steps by hand (the sweep skips them); the `areas` part's ceiling and its second server, cut off from the public map host; a real screenshot in the sweep's boot check.
5. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
6. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
7. Wave 62: this wave's bugs (the two ideas of 2026-12-26 on ground and shade among them) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. The alpha is estimated for Tuesday 29 or Wednesday 30 December, Wednesday more likely; one alpha, no earlier smaller one unless they ask.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d mends it.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
