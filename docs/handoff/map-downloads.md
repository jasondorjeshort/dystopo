# Map downloads

Updated: 2026-12-22, by main session (first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089 and its proposal (steps 1 to 14), the `wave` skill, the board's section "Map-data rework, carried from wave 55"

## Now

- The owner, 2026-12-22: "I would like to lock in and get to the final map-tiles design", naming areas as a stream, areas as first-class downloads, and "when you download this area, it gives you a polygon same as elsewhere".
- The owner's answers, 2026-12-22 (multiple choice): packs become "One kind only": everything downloaded is an area in one shared store, and a pack file is only a way to deliver tiles, unpacked into it. This reverses ADR 0079 item 4 and pulls ADR 0060's P3 forward.
- The owner on "stream": "Maps are basically streamed overlays on top of each other, informing how overlapping works. However now is a good time to look at the map download design from scratch and we can try to finish it in the next wave."
- The letter to the public tile host was never sent, so bulk download from its planet file stays out of the design until it answers.
- ADR 0089 is accepted: the owner's full review, research and critic are done (three looks, 31 objections answered). No code is being changed.
- The owner's answers, 2026-12-22 (multiple choice): build it in two waves (changed the same day to one, Next 1); an imported trail file outranks a newer public map of equal detail until "Update from ..." is tapped (ADR 0089 item 5 as written); and, asked where following an aircraft goes: "We'll delay everything else (except bug fixes) until after the map waves."
- The owner, 2026-12-22: "Don't worry about usage for this week." So usage does not hold wave 61 back until the weekly reset (2026-12-24 21:00 Denver); the PC's limit of two heavy lanes still does. No grant file is written: the meter read 59, the hold is 97. If it is reached before the reset, these words are the grant's reason, for the 7-day meter until that time.
- **No code of wave 61 goes to `origin/main` (it collects on the local branch `wave/61`) before `v0.1.60-alpha` is published** (the owner's reminder, 2026-12-22; the board's Wave 61, "Wave 60 is released first"). D60's answers (2026-12-22): T592 goes into wave 60 if its verifier says MERGE and it is merged before T557 merges, else it waits; send D60 the merge SHA, the sweep steps that reach it and its release-note line. The hold comes right after T557's merge, D60 writes before it. From the hold until D60 says the sweep's summary is read: no build, no emulator, no push from here. Until then T592 has the second heavy lane, nothing else.

## Next

1. The owner, 2026-12-22: one long wave instead of two ("If it's more work to split it up I don't like that"). The second half (T577 to T592) is on the board, both critics' objections taken in.
   T563 merged (ae68b690). T592 is in work (Opus; worktree `dystopo-wt/T592` [no-check: worktree folder outside the repo]). Then T570, T571 (after T592: `Areas.kt`), T564 and T577, each when the PC load gate passes beside wave 60's lanes.
2. While planning, re-read the carried tasks (T443e to T443f) against `main`; T457 also against T559's `RoutePlanner` and `GraphBuilds`.
3. After wave 60 comes the map wave plus bug fixes; following an aircraft (P3a, P3b) and every other queued feature wait until it is done.
