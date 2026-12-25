# Map downloads

Updated: 2026-12-24, by main session (first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089 and its proposal (steps 1 to 14), the `wave` skill, the board's section "Map-data rework, carried from wave 55"

## Now

- The owner, 2026-12-22: "I would like to lock in and get to the final map-tiles design", naming areas as a stream, areas as first-class downloads, and "when you download this area, it gives you a polygon same as elsewhere".
- The owner's answers, 2026-12-22 (multiple choice): packs become "One kind only": everything downloaded is an area in one shared store, and a pack file is only a way to deliver tiles, unpacked into it. This reverses ADR 0079 item 4 and pulls ADR 0060's P3 forward.
- The owner on "stream": "Maps are basically streamed overlays on top of each other, informing how overlapping works. However now is a good time to look at the map download design from scratch and we can try to finish it in the next wave."
- The letter to the public tile host was never sent, so bulk download from its planet file stays out of the design until it answers.
- ADR 0089 is accepted: the owner's full review, research and critic are done (three looks, 31 objections answered).
- The owner's answers, 2026-12-22 (multiple choice): build it in two waves (changed the same day to one, Next 1); an imported trail file outranks a newer public map of equal detail until "Update from ..." is tapped (ADR 0089 item 5 as written); and, asked where following an aircraft goes: "We'll delay everything else (except bug fixes) until after the map waves."
- The owner, 2026-12-22: "Don't worry about usage for this week." So usage does not hold wave 61 back until the weekly reset (2026-12-24 21:00 Denver); the PC's limit of two heavy lanes still does. No grant file is written: the meter read 59, the hold is 97. If it is reached before the reset, these words are the grant's reason, for the 7-day meter until that time.
- `v0.1.60-alpha` is published (2026-12-23 17:56Z), so wave 61's verified tasks merge to `origin/main` directly. Wave 60 is closed (`docs/tasks/wave-60.md`); both heavy lanes are this wave's.

## Next

1. The owner, 2026-12-22: one long wave instead of two ("If it's more work to split it up I don't like that"). The second half (T577 to T592) is on the board, both critics' objections taken in.
   Merged: T563, T592 (both in v0.1.60-alpha), T577 (7f6eac08), T595 (e0ad883b, T595b 356b3567), T564 (aabf035d), T570 (7c6cf07e), T596 (317b99be), T597 (fa0fddbc), T571 (47ac1e63), T584 (c2890e6b), T593 (af6fed7f), T582 (78f33d0f), T565a (d5f5ba65), T581 (9e3b6f94), T598 (21bc0058), T599 (064ac2e8), T601 (c7138b6a), T565b (abafce7a; no release until T567 to T569, T578a, T578b, T580 and T602 are in), T600 (455076b0), T603 (f2b04d8e), T578a (758a9baf), T567 (47ec066e), T605 (0d6bc317). In work, all code reviewed and green in CI, the emulator in this order: T602 (d374762e; a view was drawn three times since T565b; steps, then six tours against v0.1.60, "until whole" within 10%; blocks the release); T569 (90b5a506, holds T602; it hid two peaks at a map's edge, mended; to show: both peaks, the cold Horizon opening with maps alone, which main's needless refresh after a start made 53% slower, the sky steps); T580 (first device run partly red, being mended, then a short second run); T578b (holds T580, needs a new APK after it); T568 (32110cdd, holds T602); T574 (7a7a2ecf, off main; opens on the whole view). This PC fits one emulator and one build at a time; no build beside timings. Next: T572a once T568, T569, T578b and T580 are in. A branch's `check` is GitHub's run of its head (`docs/reference/verifying-a-task.md`, first section); the PC keeps the device steps. A viewed tile counts as an area's own until T572a (its board entry).
2. Issue #39 (the crash of 0.1.59 out of memory) stays open until a long route build has run on the owner's phone: T559's phone test passed on v0.1.60-alpha with no long build in it, and what held the memory is inferred, not measured.
3. Every other queued feature waits until the map wave is done; wave 62 is a short one for its bugs, on the board (the owner, 2026-12-23), and following an aircraft is lowered.
4. Triage ran 2026-12-24 (its scan too): the ADR predictions due an Outcome, wave 60's among them, are the bullets of `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, whose Plan is the coordinator's to run.

## Standing

- Load: every build or boot passes `tools/pc-load.ps1 -Gate`; two heavy lanes at most, no third while free memory is under 17 GB.
- A worktree is removed with the `tools/worktree-remove.ps1` of the checkout that made it (its git common dir names it); exit 4 clears by itself, retry later.
- The weather and winter waves stay delayed (the owner, 2026-12-13).
- Two branches stay unmerged on purpose: `task/T412` (ADR 0073 keeps its spike there) and `task/T402` (on the board, the owner, 2026-12-05).

## Open findings

- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`: the phone test, in v0.1.60-alpha's notes.
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`: a workaround each, no task.
