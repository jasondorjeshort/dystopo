---
paths:
  - "androidApp/**"
  - "tools/android[-_]*"
  - "tools/test_android_*"
  - "tools/sign-release.ps1"
  - ".github/workflows/release.yml"
---

# Android conventions

Detail: `docs/reference/android-*.md`, `release-realism.md`. Moved from `CLAUDE.md` (2026-12-04), text unchanged.

- Every request to the phone's loopback server carries the per-launch token (`?t=` or `X-Dystopo-Token`); debug routes exist only in debug builds, on the debug port announced in logcat (`android-app.md`). Each `*Routes.kt` file's KDoc documents its routes.
- Drive the app through the debug routes and scripts, and view the screenshots (`/screenshot`, contact sheets). Release builds are driven by taps only (`tools/android-firstrun.py`, `tools/android-ui.py`).
- **No Wi-Fi gates** (owner's rule, ADR 0023): nothing is limited to Wi-Fi; data use is steered by visible limits. **Units** are a user preference, seeded once by region (ADR 0022).
- Publishing is the `release` skill (policy ADR 0024); the release key never changes and never enters the repo.
