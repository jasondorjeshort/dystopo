# Map downloads

Updated: 2026-12-22, by main session (first checkout)
Summary: active; the final map download design (proposal 0089), then the next wave built from it
Resume: ADR 0060, ADR 0079, the `proposal` skill, the board's section "Map-data rework, carried from wave 55"

## Now

- The owner, 2026-12-22: "I would like to lock in and get to the final map-tiles design", naming areas as a stream, areas as first-class downloads, and "when you download this area, it gives you a polygon same as elsewhere".
- The owner's answers, 2026-12-22 (multiple choice): packs become "One kind only": everything downloaded is an area in one shared store, and a pack file is only a way to deliver tiles, unpacked into it. This reverses ADR 0079 item 4 and pulls ADR 0060's P3 forward.
- The owner on "stream": "Maps are basically streamed overlays on top of each other, informing how overlapping works. However now is a good time to look at the map download design from scratch and we can try to finish it in the next wave."
- The letter to the public tile host was never sent, so bulk download from its planet file stays out of the design until it answers.
- Proposal 0089 is drafted from three reports (the code, tile storage, other apps' flows). Its question 2 (a file per tile, a file per cell, or SQLite) waits for a measurement running on an emulator. No code is being changed.

## Next

1. Put the measurement into proposal 0089, choose the layout, then the critic, the revision and the ADR.
2. Plan the next wave from the ADR: re-read the carried tasks (T443e to T443f) against `main`; T457 also against T559's `RoutePlanner` and `GraphBuilds`.
3. Following an aircraft (P3a and P3b), noted for wave 61, needs a new place: the owner's choice, asked with the plan. The wave 60 session does not launch it.
