---
date: 2026-12-02
status: open
area: android
---

# Updater state read before it exists crashes a cold start

## Question

T430's verifier saw the debug app crash once on a cold start while the update check was downloading the published release. What threw, and is it T430's?

## What was tried

One crash in seven runs of the `sky-agree` step on a fresh emulator; the stack read from logcat; the code read, not run again.

## Result

`IllegalStateException: Reading a state that was created after the snapshot was taken`, thrown from `UpdateOverlay.offerShown` reading `Updater.started` (`androidApp/.../app/update/UpdateOverlay.kt`, `Updater.kt`). `started` is a `mutableStateOf` field of the `Updater` object; when the object is first touched inside a composition's snapshot, its state is created after that snapshot began, and reading it there throws. Not T430's: neither file is on its branch; both last changed in T393. Seen only on a cold start with an update check in flight, so it can reach users of every release since T393.

## Next

T440: create the updater's state before the first composition (touch `Updater` in `Application` or `MainActivity.onCreate`), or read it through a state holder created outside composition; a unit or instrumented test that first touches `Updater` inside a composition; the cold-start-with-update case in a features step.
