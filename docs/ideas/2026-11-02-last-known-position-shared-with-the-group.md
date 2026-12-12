---
date: 2026-11-02
kind: feature
related: [2026-10-29-group-positions-without-signal.md, 2026-10-30-mesh-breadcrumbs-for-search-and-rescue.md]
---

# When the estimate gives up, the last known position becomes a record the group sees

T203 draws a grey dot and "No position, last known 12 min ago" when the terrain estimate passes its spread.
That moment is exactly what a companion or a rescuer wants: the last place the phone was sure of, with
the time, the heading it was taking and the spread when it gave up. Make it a record in the group channel
(ADR 0051's sealed positions over the LAN link and the relay) so every phone in the group shows the grey
dot with its time, and keep the record on the phone so the paper sheet (T183) and the trip report (T198)
carry it. The group-positions idea covers live positions; this is the one position that matters when the
live ones stop.

## Open

- Sent automatically or on a tap (a new data flow, the owner's call).
- Whether the record carries the terrain estimate's path since the last fix (small) or only the point.

Recorded 2026-11-02 at the close of wave 26 from the coordinator's list at the owner's invitation
("moonshots welcome"). Untriaged and not sanity checked: the premises have not been read against the code.

2026-11-02 (triage): the give-up state and its wording exist (`tracking/TerrainSource.kt`, `lost()`), but
the last position, heading and spread live in memory only: nothing stores a give-up record, so the sheet
and the report cannot carry it today. ADR 0051's group channel is decided and unbuilt (stage 1b waits on
your two answers); no `GROUP` frame or `DPOS` record exists.

Plan: the local half now, one Opus-class pass (the owner, 2026-11-11: as recommended): when the estimate gives up, the last known position (point, time, heading, spread) is kept on the phone and shown on the paper sheet and the trip report; no format phones exchange. The group record waits for ADR 0051 stage 1b, sent automatically only while the trip's group sharing runs.
