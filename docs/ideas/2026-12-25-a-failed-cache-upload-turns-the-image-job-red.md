---
date: 2026-12-25
kind: chore
---

# A failed upload of the build cache turns the image job red

CI run 51838203332 on `main` (60befb07, documents only) is red though the image was built and loaded: the step after it,
"exporting to GitHub Actions Cache", lost its connection to GitHub's cache service after 6 minutes, and `buildx` failed the job
with it. The cache only makes the next run faster, so losing it should cost time and no more. A red run holds up merges,
since each one waits for a green head.

The `gha` cache backend of `buildx` takes `ignore-error=true` in `cache-to` (`.github/workflows/ci.yml`, the image job). To
check when building: that a build error still fails the job, and that the smoke steps after the build run.
