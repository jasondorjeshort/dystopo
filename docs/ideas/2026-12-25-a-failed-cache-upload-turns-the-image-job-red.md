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

Plan: one small pass, one line. In `.github/workflows/ci.yml`, step "Build the image", `cache-to` becomes
`type=gha,scope=server-image,mode=max,ignore-error=true`, with a comment that a lost cache costs time only. It is the only
use of the `gha` cache backend in the workflows.
Verify: a CI run of the task branch is green and its smoke steps after the build ran; on a throwaway branch a `RUN false` in
`server/Dockerfile` still turns the job red (delete that branch after). A lost connection to the cache service cannot be made
to happen on demand: the report says so.
Out of scope: the `actions/cache` steps, and a limit on how long the upload may take. No open task of wave 61 owns `ci.yml`.
