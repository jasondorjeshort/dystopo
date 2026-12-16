---
date: 2026-12-13
status: resolved
area: android routing, sweep features-routes
---

# The route-build notification count dips when two notifications carry the line

## Question

In T489's second verify run (features-routes, 2026-12-13) the step `route-build-notified` failed on T473's check that the
notification's "Building routes: N of M pieces" count rises: `[0, 1, 0, 3, 4, 5, 6, 7, 8]`. `_rb_watch` appends a count
only when a notification's text matches the line, so a real "0 of M" was on screen after "1 of M". Two notifications
at once, or a restarted build?

## What was tried

A read-only Sonnet chore read the run's saved step JSON (the part's `features-routes.json`, the retry run after the
memory guard stopped the first), `tools/android-ui.py` (`_rb_notes`, `_rb_watch`) and `app/areas/DownloadWorker.kt`. No
logcat or notification dump was saved for that run (T489's failure-path logcat came with the same change).

## Result

Two notifications at once is the better fit, not proven:

- Against a restart: the same watch's `afterDownload.log` reads one build start and ten partition lines, `states`
  `[null, "running", "done"]`, `last` done 9 of 9 for one area; a restarted build would count 1, 2 again.
- For two notifications: the build of a download run posts under one notification id and the build-only work under
  another (`DownloadWorker.kt`, `buildOnly`); `buildOnly` calls `tryForegroundBuild`, which posts "Building routes: 0 of
  M pieces" at once, and only then does `buildStage` skip the area another run is already building. The download run
  had handed its build to the build-only work after a connectivity stop, so both could be up. The `cancel` watch of the
  same run also read `[8, 0]`: a line from the previous build lingered when the next one started.
- `_rb_notes` keeps no notification id, tag or key, and `_rb_watch` interleaves every matching notification, so a second
  notification reads as a dip.

It can recur in any sweep where a build-only work starts while the download run still builds; one sample gives no rate.
`tools/sweep-known.json` entry `route-build-count-dip` reads a dip of this shape (a nonzero count, then 0, then a rise)
as known-red until wave 58.

## Next

- Tool side (`tools/android-ui.py`): record each notification's key from the `NotificationRecord(` line and judge each
  key's own series, or follow the notification with the highest count; save `dumpsys notification` with the logcat on a
  failure of this step.
- App side (`DownloadWorker.kt`): in `buildOnly`, check whether another run is building the area before
  `tryForegroundBuild`, so a run that will skip posts nothing; or cancel the build-only notification when it ends.

## Tool half done (T513)

- `_rb_notes(dev, keyed=True)` keeps each notification's key (`key=` of its `NotificationRecord(` line); `_rb_watch` keeps `counts` (the series of the key with the highest count) and adds `countsByKey`; `route_build_notified_step` judges each key's own series, so two ids at once no longer read as a dip; a real dip inside one key still fails.
- On a failed rise check the step saves `dumpsys notification` and the DystopoRouting log to `route-build-dumpsys-notification.txt` in the run's out dir (`out.dumpsys`), so T508 can tell which id carried the 0.
- Still open: the app half (`DownloadWorker.kt` `buildOnly`), T508. Status stays open until it lands.

## App half done (T508)

T513's saved `dumpsys notification` was never written (the step was green in its runs), so which id carried the 0 stays
unread; T508 did both halves of the Next line anyway, as the coordinator asked at T513's merge:

- `buildOnly` looks for an owed area that no other run is building (`builtElsewhere`, a pure check with a unit test)
  before it posts anything; when every owed area is under way elsewhere it ends with "another run builds what is owed:
  nothing posted".
- A build-only run that did post cancels its notification (id 157) when it ends, so no "N of M" line lingers into the
  next build.
- Left as it is: a rebuild after `graph-stale` starts at 0 under the same id; a watch over two builds of one area reads
  that as a dip, which is a real restart and not this finding's case.
