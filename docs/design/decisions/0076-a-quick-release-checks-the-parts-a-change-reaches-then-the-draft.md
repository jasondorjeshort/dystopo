# 0076. A quick release checks the parts a change reaches and the draft; the full sweep follows

Date: 2026-12-02
Status: accepted

Record: the owner's choice in chat, 2026-12-02, by multiple choice ("Reached parts + draft"); no proposal. Amends
ADR 0024 (publish after a green closing sweep) with one named exception.

## Context

The owner, between two flights on 2026-12-02, wanted fixes from the first flight on the phone before the next one
an hour after landing: "Even if we skip some checks and do them after (we did this once before and there should be a
standard for it...it may be needed later for emergency bug fixes)." A closing sweep takes about 2.5 hours and the
release steps about one more. T401 already maps a change's files to the sweep parts they reach
(`tools/sweep-parts.py`, `docs/reference/verifying-a-task.md`, The parts a change reaches) for counted reruns.

## Decision

**When.** A quick release is for a fix the owner needs on the phone before a full sweep can finish: the owner asks
for it, or a published build has a defect that loses data or blocks use (an emergency fix). Ordinary waves keep
ADR 0024's closing sweep.

**What runs before publishing.**
1. Each task's verifier as always (MERGE before merge).
2. As soon as the last fix merges, under the hold on `main`: the parts
   `python -I tools/sweep-parts.py --range <the last release's tag>..origin/main` gives (`gate.parts`; `check`
   always among them), run with `sweep.ps1 -Only <parts> -Prev <the last release's sweep folder>`; green on them,
   with ADR 0024's counted rerun for a part red for the machine's sake. When the map answers `gate.wholeSweep`, the
   release is not quick.
3. The release skill's steps 1 to 6 unchanged, the draft's install check (`-FromDraft`) included.

**The notes** say "Quick release: checked on the parts these changes reach and from the draft; the full sweep
follows." in the known-limits block.

**After publishing.** The full closing sweep runs on the tag's commit the same day; a red there is the next hotfix's
task, and its log entry names the quick release it follows. The log entry of a quick release names the parts run.

## Consequences

- A fix reaches the phone in about two hours from the last merge instead of three and a half; the parts a change
  does not reach go unchecked for a few hours, and a defect the map misses ships until the full sweep finds it.
- The `release` and `sweep` skills gain a pointer to this ADR.

Rejected: the draft check alone (nothing exercises the changed screens before publishing); no exception (today's
fixes would miss the owner's flight).

Prediction, check by 2027-02-01: no quick release's follow-up full sweep finds a red in a part the map left out.
