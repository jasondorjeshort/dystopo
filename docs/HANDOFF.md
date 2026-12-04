# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-03, at the commit that carries this file (wave 54: T439, T433, T437 merged; T434 running; the meter past its hold), by the second-clone session (`dystopo-2`), the owner moving to the PC for the next day
Resume: this file, `docs/reference/machines.md` (its second-clone paragraph), the `wave` skill, the board `docs/TASKS.md`, the log entries of 2026-12-02 and 2026-12-03 in `docs/PLANNING.md`.

## Now

- **v0.1.53-alpha is published** (a pre-release, 2026-12-03 14:55 UTC, read back; tag on cf0a27e7): T423, T427, T428, T429, T431, T432, T438. Its log entry has the sweep and the draft check. The hold on `main` is cleared. The owner gave explicit permission to publish after the session's permission classifier refused `gh release edit` once (a first; if it recurs, ask the owner the same way).
- **Merged after the tag** (in the next release): T430 (one source resolver, the Horizon view to the View range, `/agree`), T440 (no cold-start crash; `objectStateOf` in `app/ObjectState.kt`; `ComposeStatePrepareTest` refuses plain object state), T441 (the sweep's `drive` step: `drive_view`, the Mont Blanc fixture found or warned as `driveFixtureMissing`).
- **The next release's `-Prev`:** `dystopo-wt/sweep-053/out/sweep-20261202-1922` [no-check: a sibling folder]. Packs for agents: `dystopo-wt/T414/out` (no montblanc); the Mont Blanc dem, outdoors and graph files are in `dystopo-wt/sweep-053/out` [no-check: sibling folders].
- **Memory cap (owner):** "It would be best if we didn't use >40 gigabytes of ram though." At most two heavy agents at once, one emulator each, or one sweep alone.
- **The owner's ~/src scan (2026-12-03):** dystopo's leftovers are merged or superseded, except `dystopo-wt/inv-viewpoint` [no-check: a sibling folder] (uncommitted Main.kt and ProbeCommand.kt), one stash "T277 red run", and deleted `.claude/agreement` files showing in 16 old worktrees. Other repos (hatchery `task/T94`, broodforge `setup-redo-2026-11-25` with an untracked key file, the ER Workspace repos' branches) were reported to the owner and not touched.
- **ADR 0079 accepted (2026-12-03):** wants over ADR 0060's cell store and elevation sources as data; proposal 0079's part 3 (bulk map data without a central server) waits for T442 and the public host's answer. The owner: "Lets earmark this rework for the next available wave" (after the queued one).
- **Wave 55's first half runs beside wave 54 from the second PC** (its own coordinator session; planned and critic-reviewed at 32e0a361, the wave paragraph in `docs/TASKS.md`): merged 2026-12-03: T452, T442, T451 (the want's specification, adopted by ADR 0079's amendment), T443 (log entries in `docs/PLANNING.md`). **Stopped on the owner's word with the meter past its hold.** T444's implementer was finishing its `check` in `dystopo-wt/T444` on the second PC (two commits, not yet pushed when this was written): when `origin/task/T444` exists it needs a Sonnet-class verifier and the merge sequence; if it does not, relaunch from the worktree's commits. Then, one Gradle-using agent at a time there (the owner: "We're very short on ram usage"): T450, T446, T446c, T447; T446b after T437's merge. T450 and T446b stay verified `task/*` branches until wave 54's tag (the wave paragraph). The second half's drafts are re-planned after wave 54's merges with a critic. Left over there: `dystopo-wt/T442` and local `task/T442` (merged; an unnamed process holds the folder, as `T437-verify`'s here).

## Next

1. **Wave 54 is running** (planned and critic-reviewed at e923e33f; lanes in its paragraph in `docs/TASKS.md`). Merged 2026-12-03: T439, T433, T437 (log entries in `docs/PLANNING.md`). T434's implementer is running (lane A, emulator 5570). The 7-day meter read 98 after T437's merge, past the hold of 97: T436 (lane B, next), then T449, T453 (features-sky's three red steps after T430, added from T437's verification) and T420 wait for the reset (2026-12-04 about 03:00 UTC); T435 and T448 follow T434. Cleanup chores waiting: T433 (branch, worktrees T433 and T433-verify done, AVD dystopo35-T433), T437 (branch, worktree; `T437-verify` refused removal, held by an unnamed process). Chores' `worktree-remove.ps1` runs from the main checkout (`dystopo`), whose worktrees these are. The 8765 viewer is down.
2. Follow-ups into the board's Later: T438 (Cancel close to Save at text size 2.0; the naming bar should hide what it covers from accessibility); T430 (one heading for both sky views; the viewshed's aloft rule; the `/agree` 3.6 m elevation note without a pack; `sky-agree` fragility; the slow cold open); T432's (log entry); T423's (log entry); `search-tiles` red once in the first v0.1.53 draft sweep, green since.
3. Waves 51 to 53 are closed (records `docs/tasks/wave-51.md` to `wave-53.md`; Later lines naming only tasks below T300 in `docs/tasks/later-to-t299.md`; per-task figure 1.0). Still open from the close: the ADR predictions due since 2026-12-01 (ADR 0043, 0048 twice, 0052) for the next triage's scan; the brainstorm offer's answers and the rest review, if the owner left them unanswered. Hatchery had no new commits on 2026-12-03.
4. Ask the owner for the flight's diagnostic report (Settings, Report a problem): fix ages by provider, the look-down view, the moved dot.
5. Chore: a memory reading per process during the next sweep (where the 128 GB went).
6. Chores: remove worktrees T430, T430-verify, T438, T438-verify, T440, T440-verify, T441, rel-053, rel-053-assets and those Next 6 of the handoff at 9e0e3317 listed (`git show 9e0e3317:docs/HANDOFF.md`), keeping sweep-053 while it is `-Prev`; delete the merged task branches (`-d`, never `-D`) and the local `merge-check-440`; leftover AVDs; `inv-viewpoint` needs `-DiscardChanges` (ask the owner first: it holds uncommitted code).
7. The map data rework, the wave after the queued one: T443 to T447 on the board (ADR 0079's build order); T442's measurements touch no code and may run beside any wave. Part 3's proposal when T442 reports and the host has answered, or by 2027-01-15.

## Waiting on user

- **The letter to the public tile host** (may an app cut regions from its weekly planet file, or may we mirror it): drafted in chat on 2026-12-03 for you to send; tell me the answer.
- **v0.1.53-alpha on your phone:** routes inside an area downloaded as tiles; one position in every view (after a flight the sky views should agree with the map); the Flights toggle on the map; tap a recording's name to rename it. Tell me what you see.
- **The flight's diagnostic report**, and what you saw of v0.1.48 to v0.1.52 on the phone (as `git show 9e0e3317:docs/HANDOFF.md` lists them).
- **Your phones:** reconnect wireless adb when you next need them checked.

## Open findings

- As listed at 9e0e3317 (`git show 9e0e3317:docs/HANDOFF.md`); the cold-start updater finding of 2026-12-02 is resolved by T440 (promote it at the close if T440 did not).
