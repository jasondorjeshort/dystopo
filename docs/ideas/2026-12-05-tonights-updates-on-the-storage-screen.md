---
date: 2026-12-05
kind: feature
---

# Tonight's updates: the ranker's plan shown on the Storage screen before it runs

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked.

Once automatic refresh runs by T443i's ranker (`docs/TASKS.md`, "### T443i"), the phone spends data the user did not
ask for in that moment, bounded by the daily limit. The Storage screen can show what the next automatic run will do,
in the ranker's order and with its sizes, for example "Next updates: Rainier, 120 MB; then the trip corridor, 40 MB;
about 2 days at your limit", read from the same plan the worker runs (`GET /areas/refresh`). It answers "where did
800 MB go overnight" before the question is asked, and it is cheap once the plan exists: no new logic, one row and a
help text. ADR 0031: built and shown.

Plan: one implementer (Opus-class), after T443d merges (wave 56): T443d owns `app/storage/StorageScreen.kt` and `Storage.kt`
(`GET /storage` `refresh`), the two settings and `RefreshCount.kt`'s daily counter, and this row is a line below them; T443c
supplies per-cell staleness the plan reads. Files: `StorageScreen.kt` and `Storage.kt` (one row "Next updates: ..." and the
`GET /storage` field `next`), `app/help/Help.kt` (one text), a pure formatter with a JVM test (the plan's entries in order,
sizes, "about N days at your limit" from the counter's limit, nothing shown when the setting is Only when I tap Update or
nothing is due). Read the plan from the same accessor the worker runs through T443i's ranker (`ResumeCheck.kt`'s plan; the
implementer names it and does not recompute it). Verify on the emulator: Storage screen screenshot with a stale area
(`POST /areas/fixture/cells`) and without, the text in the report (ADR 0031). Out of scope: persisted pending taps and
`heldBackTried` (a later refresh task, wave 56's critic objection 3), pack steps (T443k adds them to the plan; the row reads
whatever the plan holds).
