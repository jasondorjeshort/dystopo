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
