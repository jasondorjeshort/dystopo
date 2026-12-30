---
date: 2026-12-29
status: open
area: android / downloads, sweep
---

# The percent of a download stood still for 24 s in one run of the step `list-opens`

## Question
In a run of five areas steps for T620 `list-opens` was red: the row's percent did not move for 24.2 s, the limit is 15 s. Does the app hold the download up, or was the PC busy?

## What was tried
- The step's own figures of three runs on the same APK, and of two runs of other branches without T620's change.
- The code was read for a lock that the download and T620's count of whole blocks share.

## Result
| Run | Longest stand | Count of the list |
|---|---|---|
| T620, the red run | 24.2 s | 11.3 s |
| T620, the run before | 11.2 s | 8.5 s |
| T620, the step alone | 11.7 s | 4.9 s |
| T618's verification | 9.7 s | not noted |
| T621's run | 8.4 s | not noted |

- The percent went from 2 to 20 at once, 32 s after the start, and the download ended well.
- No shared lock was found. The fixture of the red run also took longer to build than in the others, which speaks for a busy PC; it is not proven.
- The log of the red run begins after the stand, so nothing shows what the app did in it.
- Even without T620 the step uses more than half of its limit.

## Next
- Keep the log from the step's start, with the time of each block written, so that a second red can be placed.
- If it comes again in a sweep with the PC alone, look at the app and not at the limit.
