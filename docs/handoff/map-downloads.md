# Map downloads

Updated: 2026-12-29, at commit ce7c49a57, by D62 (main session, first checkout)
Summary: active; the map download design of ADR 0089; wave 62 builds the rest and ships as v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too: commands, reviews, agents; read its last lines first)

## Now

- **T586** (maps from another phone are areas) is merged: 6c234d533. Open finding: `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`. The two-phone run is `tools/android-two-phones.py`; the pair needs 21 GB free (load gate at 15 GB).
- **T621** (a pinned map for the sweep's server) is merged: ecaab2081. An areas step needs the set `out/areas-cache` in the main checkout (`python -I tools/areas-cache.py check` says whether it is there).
- **T622** (the Panorama's "List view" button goes; the owner) is merged: 3e56d8923; its frames were sent to the owner.
- **T620** is merged (5eb420697). The idea on the wrong "map tiles only" stays open; so does the finding on `list-opens` (`docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`): a second red there is looked at in the app, not in the limit.
- **T587** (packs become areas) is on `task/T587`; reviewed three times by reading at 289d02320. Its first device run (`out/sweep-20261229-1833` in its worktree) was red before any tidying step: faults of the script, so **nothing is shown yet about a lost or a kept tile**. Its implementer takes in `main`, mends the steps, looks at the space reserve of the unpacker and debugs on a device; then an independent verifier runs the whole part again. **T585 on `main`, in no release, has the unmended delete, so v0.1.62-alpha does not ship without T587.** The run: `tools\sweep.ps1 -Only upgrade -PrevRelease v0.1.61-alpha -NoSkips -PartTimeouts upgrade=7200`; read `asked.tiles` and `asked.others` by eye.
- **T583b** (a refresh fetches only what changed) is merged: ce7c49a57. Open finding: `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`, worth a step before the release if there is room.
- Code on `main` since v0.1.61-alpha: T583b, T585, T586, T618, T619, T620, T621, T622; no hold. The weekly meter read 60 % on 2026-12-29 (resets Dec 31, 21:00).

## Next

1. T587: its implementer's report, an independent verifier with the whole `upgrade` part, the merge, log, cleanup. `JAVA_HOME` on this PC is `C:\Program Files\Java\jdk-21`.
2. T589: the owner's answer to the two questions below goes to its implementer.
3. T589 is being built on `task/T589`, cut from the unmerged `task/T587` (code and CI only; it merges after T587); T590, T591 in series, T578e if there is room (T583b and T578e may be dropped if late). One emulator run at a time.
4. The closing sweep, whole, and v0.1.62-alpha. It adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, the checks in the board's Later that were made weaker, and `edit-shape` (T619's last fixes ran on the implementer's emulator only). `pieces-plan` was red in both whole `areas` runs (an idea of 2026-12-28); `startup` can be red by `tiles` alone.
5. At the close: the update from the base (Hatchery `main` 8ff857e held both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until v0.1.62-alpha.
6. Wave 63: the bugs (the ideas of 2026-12-26 to 2026-12-29, the route card's two gaps), the owner's two choices below, T604 and T623 (both in `SkyGround.kt`). Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

## For the owner

- **Asked on 2026-12-29, for T589; both flows stay until they answer:** (1) "Download from a link" (paste the address of a map file): goes with the old downloader (recommended; the browser and Import do the same), or stays, rebuilt as a small fetch. (2) The ready-made maps of the user's own server ("From server", "Choose from server"): go, areas come from that server through the editor (recommended), or stay, and most of T589 waits.
- Chosen on 2026-12-29, for wave 63: a changed shape fetches only the new ground (`docs/ideas/2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md`), and an area shows its map data's date (`docs/ideas/2026-12-29-an-area-can-show-how-old-its-map-data-is.md`).
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good); T619: closer sizes, and a download that ends at the budget; T622: the button is gone.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 63.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
