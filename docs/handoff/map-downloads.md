# Map downloads

Updated: 2026-12-22, by main session (first checkout)
Summary: active; the final map download design is ADR 0089; the first of its two waves is being planned
Resume: ADR 0089 and its proposal (steps 1 to 14), the `wave` skill, the board's section "Map-data rework, carried from wave 55"

## Now

- The owner, 2026-12-22: "I would like to lock in and get to the final map-tiles design", naming areas as a stream, areas as first-class downloads, and "when you download this area, it gives you a polygon same as elsewhere".
- The owner's answers, 2026-12-22 (multiple choice): packs become "One kind only": everything downloaded is an area in one shared store, and a pack file is only a way to deliver tiles, unpacked into it. This reverses ADR 0079 item 4 and pulls ADR 0060's P3 forward.
- The owner on "stream": "Maps are basically streamed overlays on top of each other, informing how overlapping works. However now is a good time to look at the map download design from scratch and we can try to finish it in the next wave."
- The letter to the public tile host was never sent, so bulk download from its planet file stays out of the design until it answers.
- ADR 0089 is accepted: the owner's full review, research and critic are done (three looks, 31 objections answered). No code is being changed.
- The owner's answers, 2026-12-22 (multiple choice): build it in two waves (changed the same day to one, Next 1); an imported trail file outranks a newer public map of equal detail until "Update from ..." is tapped (ADR 0089 item 5 as written); and, asked where following an aircraft goes: "We'll delay everything else (except bug fixes) until after the map waves."
- The owner, 2026-12-22: "Don't worry about usage for this week." So usage does not hold wave 61 back until the weekly reset (2026-12-24 21:00 Denver); the PC's limit of two heavy lanes still does. No grant file is written: the meter read 59, the hold is 97. If it is reached before the reset, these words are the grant's reason, for the 7-day meter until that time.

## Next

1. The owner, 2026-12-22: one long wave instead of two ("If it's more work to split it up I don't like that"). The second half (T577 to T592) is on the board and its critic runs; T565b, T570 and T572a on wait for its report.
   T563 is launched (Opus, worktree `dystopo-wt/T563`). [no-check: worktree folder outside the repo] T592 (a bug that can lose an imported map), T571 (emulator) and T564 (its wait on T554 is over) come next, each when the PC load gate passes beside wave 60's two lanes.
2. While planning, re-read the carried tasks (T443e to T443f) against `main`; T457 also against T559's `RoutePlanner` and `GraphBuilds`.
3. The waves after wave 60 are the two map waves plus bug fixes; following an aircraft (P3a, P3b) and every other queued feature wait until both are done.
