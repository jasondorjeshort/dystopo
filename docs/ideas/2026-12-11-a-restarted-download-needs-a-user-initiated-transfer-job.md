---
date: 2026-12-11
kind: bug
related: [../findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md]
---

# An area download the system restarts in the background waits for the screen

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md` (open; no task for it; T473 covers the route build, not this).

When the process dies mid-download, the system's job restart starts the worker, but Android refuses its foreground request (`ForegroundServiceStartNotAllowedException`, logged by the resume code as a known case), so the tile-cache gate stays shut until the screen opens and the row's "Continues by itself" is untrue. The finding proposes (1) starting the resume through a user-initiated data transfer job (the platform's way for a long transfer the user asked for, with its own notification; T156's follow-up named it), so a background restart has a notification and the gate opens; (2) until then, the row says the download goes on when the app is opened (wording for the owner, ADR 0031); (3) on a real phone, kill a long download with the app closed and read whether it resumes, with `dumpsys jobscheduler` and the notification shade (the emulator cannot show how often a real phone grants the request).

Plan: one Opus-class pass, the job now with the words beside it (the owner, 2026-12-11: "We want all downloads to have a notification... We also want downloads to be automatic (with optional opt-in/opt-out) to whatever degree possible."). A user-initiated data transfer job on API 34 and later (`RUN_USER_INITIATED_JOBS`, an install-time permission with no prompt), its own notification, an `areas` resume path that falls back to today's behaviour below API 34, and the restarted download's row worded honestly. Verify on an emulator at API 34 with a kill mid-download; screenshots of the notification and row.
