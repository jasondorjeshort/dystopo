---
date: 2026-11-27
status: resolved
area: android / area downloads, background resume
---

# An area download that the system restarts in the background waits for the screen

## Question

After wave 49's tile-cache gate (T379) and launch gate (T387), does an area download that was running when the
process died still go on by itself, as its row says ("Continues by itself")?

## What was tried

T387's verifier, 2026-11-27, on an API 35 emulator with the branch's debug build (head 52d6b681): a drawn area in a
public test area was downloading in direct mode (151 tiles); the process was killed with `kill -9` at 73 tiles with
the app in the background. No restart came by itself in three minutes; the pending job was then run with
`cmd jobscheduler run -f`.

T387's implementer ran the same kill on its own emulator: there the job started the process, the worker's foreground
request was granted, and the download went on from its cursor under its notification.

## Result

- In the verifier's run the job started the process and the areas' resume check started the download from its
  cursor, but Android refused the worker's foreground request (`ForegroundServiceStartNotAllowedException`: a
  foreground service may not be started from the background; logged by the resume code as its known case). So there
  was no notification and no notified work.
- With no screen and no notified job the tile cache's gate stays shut (ADR 0071, T379), and the download needs the
  whole index: it sat at its manifest, 0 fetched, for about a minute. Once the app was opened it went on at once,
  from 73 of 151 tiles to the end.
- Before T379 the same resume ran with no notification: silent work, which ADR 0071 rules out. So the stall is the
  rule working, not a fault of T387; what is missing is a start that Android grants, or a word to the user.
- Not measured: how often Android grants the foreground request to a job-started worker on a real phone (it depends
  on why the process was started and on the phone's state), and whether `main` before T379 behaved as described
  (read from the code, not run).

## Next

1. A task for the next wave: start a download's resume through a user-initiated data transfer job (the platform's
   way for a long transfer the user asked for, with its own notification; T156's follow-up named it), so that a
   restart in the background has a notification and the gate opens.
2. Until then the row's "Continues by itself" is untrue when the foreground request is refused: the row should say
   that the download goes on when the app is opened (wording for the owner, ADR 0031).
3. On a real phone: kill a long download with the app closed and read whether it resumes, with
   `dumpsys jobscheduler` and the notification shade.

## Resolved (T508, 2026-12-15)

Next 1 and 2 landed; ADR 0046's amendment of 2026-12-15 is the durable record. On API 34+ a download started on screen
runs as a user-initiated data transfer job (`app/areas/DownloadJobService.kt`), which sets its notification first, so the
tile cache's gate opens in a restart too. Measured on the API 35 emulator (T508's scenario, Rainier's box, 2,406 tiles):

- On screen: `runner` `job`, `dumpsys jobscheduler` `userInitiatedApproved: true (started as UIJ: true)`, notification 156
  flags `ONGOING_EVENT|ONLY_ALERT_ONCE|USER_INITIATED_JOB`, "Downloading T508 job", "1,339 of 2,406 tiles".
- Home: the count went on (1,550 to 1,757 in 6 s), the process perceptible (`prcp F/`); `am kill` left the pid alone.
- `kill -9`: the job pending again (`started as UIJ: false`, `Num system stops: 1`, `Ready: true`), no restart in 60 s on
  the quiet emulator; at the screen going off and on it started at once from the background (new pid, `started as UIJ:
  true`, notification 156 `USER_INITIATED_JOB`, "2,116 of 2,406 tiles"), resumed from the record's cursor (90 whole rows,
  trigger `job`) and finished the download (2,406 of 2,406) with the app still in the background.
- The row: "Continues by itself" with the job pending after a lost network; "Continues while Dystopo is open" when the
  schedule was refused (`POST /areas/download/job?fail=1`, the chain's worker ran it).

Still open, for a real phone (Next 3): how soon the system looks at a ready job after a kill outside the emulator (here a
network change or the screen going off started it; nothing did for 10.5 minutes otherwise), and a reboot (the job is not
persisted; the boot's check and the chain keep that case, with today's words).
