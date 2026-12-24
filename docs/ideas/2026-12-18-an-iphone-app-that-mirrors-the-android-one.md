---
date: 2026-12-18
kind: feature
related: [2026-11-08-one-strings-registry-and-localisation.md, 2026-12-24-the-map-in-any-browser-with-no-server.md]
---

# An iPhone app that mirrors the Android one

The owner, 2026-12-18: "I'd like it to mirror the android one (or vice versa), which means a pretty significant...
formalization...and likely redesign of the UI." And: "I do think labeling this as a long term goal is important now
but it might be the only current step."

PLANNING already keeps iOS open (`docs/PLANNING.md`: "Don't preclude", the phasing table's Later row, hard rule 2 on
formats other clients read). This file makes the iPhone app a named long-term goal, with what it would take.

Anchors: `shared/build.gradle.kts` (JVM and Android targets, no iOS target); `androidApp/` (the UI is Jetpack
Compose over MapLibre Android); ADR 0053 (the controls document an iOS client reads) and ADR 0061 (the launch runner
moves to commonMain once an iOS target exists), both with predictions keyed to the first iOS task.

## Open

- **No Mac.** Building and running the iOS simulator needs macOS. A GitHub Actions macOS runner could compile an
  iOS target of `shared` without one, but the agent-testable rule (debug routes, a device tour) needs a simulator
  agents can drive, so app work waits for a Mac.
- **The UI shape, a major choice** (proposal, critic, ADR): Compose Multiplatform (the Compose UI moves into shared
  code and iOS mirrors Android by construction; only the map view stays per platform) against SwiftUI built to a
  written UI spec (native feel; every UI change paid twice). Leaning: Compose Multiplatform, for a one-person
  project whose UI is already Compose.
- **Until then:** an Android UI redesign or formalization should keep the UI movable to shared code (no new
  Android-only UI dependencies where a multiplatform one serves), so the later move is not a rewrite.
- **Licensing:** the App Store against GPL distribution (`docs/PLANNING.md` › Licensing) is settled before an iOS
  release.

Waits: a Mac. "I don't have a mac nor any reasonable way to get a hold of one in the near future. I do think
labeling this as a long term goal is important now but it might be the only current step." (the owner, 2026-12-18)
