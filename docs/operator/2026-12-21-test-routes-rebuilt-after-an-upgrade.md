**Test on the phone: a route network owed after an upgrade builds under its notification and goes on at Home; a route asked meanwhile is redrawn on it once built (T559, issue #39).**
It waits on the owner because only the phone holds a state-sized area and runs Android 12, where a background start of the
build's foreground is refused; the emulator has API 35 only. The reasoning: `docs/reference/android-app.md` › The route network
built under the download's notification (T559's paragraph).

Do: install the release with this change, open the app (no route asked) and watch the shade and the area's row in Offline maps for a minute; if the row says "Routes: building", press Home for ten minutes, then open the app and plan a walk inside the area, leaving the card open until the row says "Routes: ready"; send Settings > About and advanced > Report a problem > Send diagnostics either way.
Expect: either "Routes: ready" within a minute with no long build (the graph v0.1.59 finished is already current, only its mark is rewritten), or "Building routes: N of M pieces" in the shade within seconds of the opening, still counting after ten minutes at Home; the walk first on the roads near each end ("still being built"), then redrawn by itself once the build ends; no crash. Send the diagnostics file and say which case you saw.
Release: next alpha

Takes a few minutes, or about half an hour if a build runs. When done: the coordinator deletes this file and records what the
phone showed in T559's follow-up (the diagnostics file's heap figures if it ran out of memory again).
