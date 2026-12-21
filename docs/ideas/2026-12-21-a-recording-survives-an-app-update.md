---
date: 2026-12-21
kind: feature
related: [2026-12-19-in-app-whats-new-card-after-an-update.md]
---

# A recording survives an app update

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

Before it installs, the in-app updater saves and closes an active recording, and after the restart offers to resume it
(or resumes it on its own when the update was the only interruption). Anchors: `androidApp/.../app/update/UpdateInstaller.kt`
(its KDoc: Android stops the process and replaces the app), `androidApp/.../app/tracking/RecordingStatus.kt`. Wave 59's
draft check once lost a track that was still recording when the new APK went in (finding
`docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`).

Waits: at rest — "Record at rest" (the owner, 2026-12-21)
