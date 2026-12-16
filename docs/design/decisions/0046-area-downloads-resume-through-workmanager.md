# 0046. Area downloads survive the background and the process through one WorkManager chain

Date: 2026-10-27
Status: accepted (T156; auto-resume without a toggle is the owner's requirement of 2026-10-26; amended 2026-12-11, T473; amended 2026-12-15, T508)

Record: task T156 (`docs/TASKS.md`, wave 21), the idea of 2026-10-26 on interrupted area downloads (deleted on
the T156 branch; its in-process half is T151), the wave 21 research on long resumable downloads on Android 12 to
15 (the coordinator's `out/wave21-research/T151-resume-downloads.md`, summarised in T151's and T156's task text),
the wave 21 critic ("a short ADR with named conditions is enough for WorkManager").

## Context

An area download is a daemon thread of the app process (`AreaDownload`). T151 gave it a cursor over T152's rows,
a repair at start, a cheap check (`ResumeCheck`) on app start, on coming to the foreground and when a run ends,
and a backoff with stops that never override the user. Nothing ran it when the app was in the background for long
or its process was gone: the system may freeze or kill a background process at any time, and the next app start
can be days away. The owner (2026-10-26): losing service during a big download is normal, so the phone has to pick
it up again later without being asked, and not only at launch.

The research found no surveyed map app that resumes by itself: two open-source apps run a `dataSync` foreground
service with `START_NOT_STICKY`, cancel at the Android 15 timeout and have no boot receiver; a third resumes only
by hand; the closed apps' behaviour was not established. So there is no split to turn into a setting (ADR 0044):
auto-resume is the behaviour, with no toggle, and data use stays steered by the visible size and the pinned budget
(ADR 0023; no Wi-Fi gate).

What the emulator showed (API 35, T156's runs; the report has the numbers): a non-expedited worker started in
the background that calls `setForeground` gets `ForegroundServiceStartNotAllowedException` ("mAllowStartForeground
false"); started while the app is on screen it gets the foreground. WorkManager stops a running worker when the
network goes (`STOP_REASON_CONSTRAINT_CONNECTIVITY`), keeps the work `ENQUEUED` and runs it when the network
returns, in the living process or in a new one (after `am kill` of the cached process, JobScheduler started a new
process for the job within 5 s of the network's return, with no activity). With the `dataSync` timeout shortened
to 30 s (`device_config`), WorkManager 2.10.5 stopped the worker with `STOP_REASON_FOREGROUND_SERVICE_TIMEOUT` and
ran it again at once as a plain job. After `adb reboot` with a download running, WorkManager's boot receiver
started the process, its job ran the worker (which got the foreground that time, inside the boot broadcast's
window) and the download finished without the app being opened. One more
fact shaped the design: in the background a cached app's network is blocked outside a job (`dumpsys netpolicy`:
`blocked=APP_BACKGROUND`), and WorkManager's in-process scheduler runs a due step in a living process before
JobScheduler's job starts (the job then finds the work "already enqueued" and holds itself open while it runs), so
a download started in that window failed every tile in three seconds.

## Decision

1. **One unique one-time work**, `area-download` (`app/areas/DownloadWorker.kt`), WorkManager 2.10.5 with the
   constraint `NetworkType.CONNECTED`, never `UNMETERED` or `NOT_ROAMING` (ADR 0023), and exponential backoff
   (30 s) for a run that fails outright. The constraint is the connectivity trigger: no `ConnectivityManager`
   callback of our own. WorkManager's own persistence is the reboot trigger: no boot receiver of our own.
2. **The worker adds no resume logic.** A run reads the records (T151's repair at start), watches a download
   already running or runs T151's check with the trigger `worker` (which, like the user's triggers, skips the
   backoff's wait: the chain's delay and constraint were the wait), and watches downloads while they follow one
   another. At the end it appends the next step (`APPEND_OR_REPLACE`, a child of the running work) when a record
   may still resume, at that record's T151 backoff (at least 30 s; 10 min for a record its check left ready),
   else the chain ends. A cancelled, stopped or refused record ends it (T151's reasons).
3. **The hand-over.** Every `AreaDownload.start` enqueues the work: a user's start (`trigger` `user`: Download,
   Retry, a trip's corridor) with `REPLACE`, so a fresh worker runs now instead of after a backoff the chain was
   waiting out, and every other start with `KEEP`. A check that finds a record that may resume and starts nothing
   enqueues it with `KEEP` at the backoff's end, which is how the chain comes back after a force-stop.
4. **The foreground.** The worker asks for the foreground with `FOREGROUND_SERVICE_TYPE_DATA_SYNC` and a
   notification on the channel "Area downloads": the title "Downloading <name>", the text "N of M tiles" with a
   progress bar ("Getting the tile list" before the manifest), and Cancel. The call is wrapped: refused (a run
   started in the background, or Android 15's six hours a day of `dataSync` spent), the run goes on as a plain job,
   which the system stops after about ten minutes. Cancel reaches `DownloadCancelReceiver` (not exported, only its
   `PendingIntent`), which is the user's cancel (`AreaDownload.cancel`, kept in the record, never resumed).
5. **A stop.** When the system stops the worker (the constraint, the job's time, the foreground service's timeout,
   quota) with the app in the background, `AreaDownload.pause` ends the walk as a network stall (the cursor saved,
   the record partial with "The download paused in the background.", no failure counted) and WorkManager runs the
   stopped work again. With the app on screen the download goes on in the process (a lost network stalls the walk
   by itself). A stop by the app (a tap's `REPLACE`) leaves the download alone.
6. **The notification permission.** `POST_NOTIFICATIONS` is asked through `tracking/NotificationPrompt.kt` at
   the first Download in the area picker, not at launch, once for recording and downloads together; denied, the
   download runs the same (the foreground notification then shows only in the system's task manager).
7. **Initialisation**: WorkManager's default `androidx.startup` initializer. A process the system starts for the
   job runs `DystopoApp.onCreate` either way (the loopback server, the records), and the default configuration
   is all the chain needs, so a `Configuration.Provider` on `DystopoApp` would be code with nothing to configure.
   Revisit if a custom executor, logging level or on-demand initialisation is wanted. (Revised 2026-12-15, T508: a
   `Configuration.Provider` now caps WorkManager's job ids; see the amendment.)
8. **The manifest**: `FOREGROUND_SERVICE_DATA_SYNC`; WorkManager's `SystemForegroundService` merged with
   `foregroundServiceType="dataSync"` (`tools:node="merge"`); the receiver. WorkManager's own manifest brings
   `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE` and its job service.
9. **The network in the background.** A download starts in the process only while the app is on screen or the
   process's network is usable (`ConnectivityManager.getActiveNetwork` answers null for a blocked app); otherwise
   the check leaves a ready record to the chain. A worker in the background waits for a usable network (5 s polls,
   up to 9 min, then `Result.retry()`) before its check, which is the moment JobScheduler's job unblocks it.
10. **Debug**: `GET /areas/resume` `chain`: the work's state, attempts, last stop reason, next run time and
   network constraint, and this process's runs (foreground or the refusal, what the check started, what was
   watched, the outcome); log tag `DystopoResume`.

Not covered: a user's force-stop cancels WorkManager's jobs until the app is next opened; nothing can fix that, and
T151's start trigger then runs the check, which enqueues the chain again. A periodic safety net (6 to 12 h, only
while a record is unfinished) is not built; it comes if a device ever shows the chain lost without a force-stop.

## Rejected alternatives

- **An own `dataSync` foreground service** (what the surveyed apps do): survives the background, but nothing
  starts it after a process death or a reboot (Android 15 forbids starting a `dataSync` service from
  `BOOT_COMPLETED`), and it needs its own connectivity watch. WorkManager gives both.
- **User-initiated data transfer jobs** (JobScheduler, API 34+): no standby quota, but they must be scheduled while
  the app is visible (not for an unattended resume), have no Jetpack wrapper and would double the code beside the
  WorkManager path older phones need. Worth a look for the tap's start only, later.
- **`DownloadManager`**: survives everything, but one URL to one file; an area is up to hundreds of thousands of
  small tile requests that go through the app's own fetcher, cache and validation.
- **A periodic worker**: replaced by the constraint-driven chain (above).

## Consequences

- WorkManager 2.10.5 and its transitive set enter the app: Room 2.6.1 and its SQLite, `androidx.startup`,
  lifecycle-service, concurrent-futures, tracing; all Apache-2.0, `licenseCheck` the proof. About a megabyte of
  APK and a small Room database in the app's files.
- The app process now also starts in the background for the job (the loopback server and records come up with
  it), as it does for any job.
- Two backoffs exist: T151's in-process timer and the chain's step delay, both read from the record's
  `autoResume.nextAt`, so they agree; the one-download-at-a-time rule and the check's coalescing absorb a double
  trigger.
- A background-started run is a slice of about ten minutes, so a phone left alone for days advances in slices
  (Doze and the standby buckets set how often); a foreground run has up to six hours a day.

## Amendment 2026-12-11: a second unique work, the build-only work (T473)

The owner, 2026-12-10, on the route network built with no notification ("We want background work, but with some note that
it's ongoing."; ADR 0071's record line). Item 1's one unique work gains a second beside it, `area-graph-build` (the same
`DownloadWorker` class, an input flag), for the area graphs alone:

- The download's run keeps its `CONNECTED` constraint (ADR 0023) and goes on, still in the foreground and under the same
  notification id, into the build of the area it just finished, before the next queued download starts; at its end it
  builds the held areas' graphs still owed.
- Any stop of that run (the constraint, a tap's `REPLACE`, the system) hands the build to `area-graph-build`: no network
  constraint (the build needs none), `KEEP`, its own notification id. Asked at an opening and by a route request too.
- In a process the system started for it with no screen (after a kill or a reboot), or refused the foreground (started off
  the screen), it ends with success and no follow-up: no retry, no chain, so no process is woken again for it; the next
  opening or route asks again. While a download's run is active in the process it ends at
  once (that run builds after its downloads).
- The build runs only on screen or under the notification (`Foreground.blockForWork()`, ADR 0071 rules 1 and 3).
  `GET /areas/resume` `chain.build` is its state.

Predictions (the trigger scan reads these).
- Prediction, check when the owner's phone next runs a large area download over a day with the app closed: the
  record advances without the app being opened, and `GET /areas/resume` `chain` shows runs with stop reasons.
- Prediction, check by 2027-04-30: no report of a download resumed after the user cancelled it.

## Amendment 2026-12-15: the user-initiated job runs the download on API 34+ (T508)

The finding of 2026-11-27 (`docs/findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md`): a
worker the system restarts after a process death in the background is refused the foreground on API 35, so the tile
cache's gate stays shut (ADR 0071) and the download waits for an opening while its row said "Continues by itself". The
owner, 2026-12-11: "We want all downloads to have a notification... We also want downloads to be automatic ... to whatever
degree possible." The survey of 2026-12-13 found no source on whether a killed user-initiated job comes back and may post
its notification from the background, so T508 measured it first (API 35 emulator, a probe job holding only its notification):

- Scheduled on screen: `RESULT_SUCCESS`, started at once, `started as UIJ: true`, priority MAX, the notification flagged
  `USER_INITIATED_JOB`. After Home the process stays perceptible (`IMPF`) and `am kill` leaves it alone.
- After `kill -9`: the job is pending again (`STOP ... unexpectedly disconnected`, `Ready: true`, `Num system stops: 1`) but
  not started at once; it started at the system's next look at the queue (a network change, the screen going off: within
  4 s), from the background, as a user-initiated job (`started as UIJ: true`) with its notification set and the process
  perceptible again. On a quiet emulator nothing restarted it for 10.5 minutes.
- The running job's execution limit rolls forward (no stop at the slot's first timeout in 7 minutes).

So, changing items 1, 3 and 7 for API 34 and above:

- **The runner.** A download started with the app on screen (a tap, Retry, the resume check at an opening) is scheduled as
  a user-initiated data transfer job (`app/areas/DownloadJobService.kt`, `RUN_USER_INITIATED_JOBS`, network any per ADR
  0023, not persisted across a reboot: the boot's check and the chain keep that case). Its first act is `setNotification`
  with the download's notification (same id, words and Cancel); then it runs the worker's body (`DownloadWorker.runDownloads`,
  T151's check and cursor, T473's build stage) under that notification. Its end: nothing left, finished; a record to resume
  after a run that watched one, the system's retry; anything else, the chain's step as item 1 has it.
- **One runner.** While the job runs in the process a new start joins it; while it runs or is pending the chain's run ends at
  once and the resume check keeps no chain for it. A schedule the platform refuses (`RESULT_FAILURE`, off the screen) leaves
  the chain to run it as before, as does API 33 and below.
- **A stop.** `onStopJob` pauses the walk as item 3's system stop does and asks the system to run it again, except after the
  user's Stop in the system's task manager (`STOP_REASON_USER`: the platform never reschedules it); the next opening resumes
  it on screen.
- **Item 7 revised.** `DystopoApp` is the `Configuration.Provider` (the `androidx.startup` initializer removed in the manifest)
  only to cap WorkManager's job ids at `Int.MAX_VALUE - 1000` (`setJobSchedulerJobIdRange`); the job takes
  `Int.MAX_VALUE - 156`, which no WorkManager job can take.
- **The row.** An unfinished download's row says "Continues by itself" only while the job holds it (pending or running) or
  below API 31 (where the worker's restart keeps its foreground); otherwise "Continues while Dystopo is open" (ADR 0031: built
  and shown in T508's report).

Prediction (the trigger scan reads it): check when the owner's phone next runs an area download that the system kills in
the background: `GET /areas/download` `job.starts` above 1 with the notification shown, without an opening.
