# Map downloads

Updated: 2026-12-23, by main session (first checkout)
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
- `v0.1.60-alpha` is published (2026-12-23 17:56Z), so wave 61's verified tasks merge to `origin/main` directly. Wave 60's session still closes its wave (T594's verification, its log): one heavy lane is ours until it says otherwise.

## Next

1. The owner, 2026-12-22: one long wave instead of two ("If it's more work to split it up I don't like that"). The second half (T577 to T592) is on the board, both critics' objections taken in.
   Merged: T563, T592 (both in v0.1.60-alpha). In work, one worktree each in `dystopo-wt`: T570 (format review by fable taken in; build, `check` and figures next, then runner and judge), T577 (written; light builds), T564 (written; waits for a lane). Then T571 and T593; T595 (CI red since 2026-11-23) after T594. Before T584: T570's review leaves the trunk writer's index in memory (a few million tiles at most on a phone).
2. While planning, re-read the carried tasks (T443e to T443f) against `main`; T457 also against T559's `RoutePlanner` and `GraphBuilds`.
3. After wave 60 comes the map wave plus bug fixes; following an aircraft (P3a, P3b) and every other queued feature wait until it is done.
