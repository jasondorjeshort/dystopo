---
date: 2026-12-11
kind: bug
related: [../findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md]
---

# An area download the system restarts in the background waits for the screen

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md` (open; no task for it; T473 covers the route build, not this).

When the process dies mid-download, the system's job restart starts the worker, but Android refuses its foreground request (`ForegroundServiceStartNotAllowedException`, logged by the resume code as a known case), so the tile-cache gate stays shut until the screen opens and the row's "Continues by itself" is untrue. The finding proposes (1) starting the resume through a user-initiated data transfer job (the platform's way for a long transfer the user asked for, with its own notification; T156's follow-up named it), so a background restart has a notification and the gate opens; (2) until then, the row says the download goes on when the app is opened (wording for the owner, ADR 0031); (3) on a real phone, kill a long download with the app closed and read whether it resumes, with `dumpsys jobscheduler` and the notification shade (the emulator cannot show how often a real phone grants the request).

Question: should a restarted download get a user-initiated data transfer job (API 34 and later; it needs the `RUN_USER_INITIATED_JOBS` permission, a job's own notification, and an `areas` resume path that falls back to today's behaviour below API 34), or only an honest row until then? Recommendation: both in order, the words first (a one-line change, built and shown with screenshots, ADR 0031) and the job as its own pass after the owner's real-phone kill test of the finding, because the emulator cannot show how often a real phone grants the foreground request and the job adds a permission and a notification the owner sees. Not in code today: no `UserInitiated` job or `ForegroundServiceStartNotAllowed` handling in `androidApp/src` beyond the resume code the finding names.
Options: (a) build the words now and the job after your phone test; (b) build the job now, words at once beside it; (c) the words only, and drop the job (the download waits for the screen, said plainly).
Answer: "We want all downloads to have a notification. I don't know what a permission is in this context. We also want downloads to be automatic (with optional opt-in/opt-out) to whatever degree possible." (the owner, 2026-12-11). Read by the coordinator as (b): the job now, the words beside it; RUN_USER_INITIATED_JOBS is an install-time permission the user never sees a prompt for.
