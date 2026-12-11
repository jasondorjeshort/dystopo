---
date: 2026-12-02
status: resolved
area: android
promoted_to: docs/reference/android-app.md
---

# Updater state read before it exists crashes a cold start

## Question

T430's verifier saw the debug app crash once on a cold start while the update check was downloading the published release. What threw, and is it T430's?

## What was tried

One crash in seven runs of the `sky-agree` step on a fresh emulator; the stack read from logcat; the code read, not run again.

## Result

`IllegalStateException: Reading a state that was created after the snapshot was taken`, thrown from `UpdateOverlay.offerShown` reading `Updater.started` (`androidApp/.../app/update/UpdateOverlay.kt`, `Updater.kt`). `started` is a `mutableStateOf` field of the `Updater` object; when the object is first touched inside a composition's snapshot, its state is created after that snapshot began, and reading it there throws. Not T430's: neither file is on its branch; both last changed in T393. Seen only on a cold start with an update check in flight, so it can reach users of every release since T393.

Resolved by T440, merge commit `152ebd1f`: every object-level Compose state now goes through `objectStateOf` (`app/ObjectState.kt`), which makes the state inside a short applied snapshot so any later snapshot can read it, including `Updater.started`. `UpdaterColdStartTest` reproduces the finding's exception before the fix and passes after it; `coldupdate` in `tools/android-ui.py` ran 10 of 10 green on an emulator. The rule is in `docs/reference/android-app.md`.
