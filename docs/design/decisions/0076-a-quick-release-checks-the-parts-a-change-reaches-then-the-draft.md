# 0076. Three tiers of release: normal, fast and urgent; the checks a faster tier skips follow it

Date: 2026-12-02
Status: accepted

Record: the owner's choices in chat, 2026-12-02 ("Reached parts + draft" by multiple choice, then "Let's have three
tiers of release - normal fast and urgent ... the standard should be doing a faster release is okay then we follow
with the checks - doing a followup release if needed"); no proposal. Amends ADR 0024 (publish after a green closing
sweep): that is now the normal tier.

## Context

The owner, between two flights on 2026-12-02, wanted fixes from the first flight on the phone before the next one:
"Even if we skip some checks and do them after (we did this once before and there should be a standard for it...it
may be needed later for emergency bug fixes)." A closing sweep takes about 2.5 hours and the release steps about one
more. T401 already maps a change's files to the sweep parts they reach (`tools/sweep-parts.py`,
`docs/reference/verifying-a-task.md`, The parts a change reaches).

## Decision

Every tier keeps each task's verifier (MERGE before merge), the hold on `main`, and the release skill's steps 1 to 6,
the draft's install check (`-FromDraft`) included. They differ in what runs before publishing:

| Tier | Before publishing | About, from the last merge |
|---|---|---|
| **Normal** | the full closing sweep (ADR 0024) | 3.5 h |
| **Fast** | the parts `python -I tools/sweep-parts.py --range <the last release's tag>..origin/main` gives (`gate.parts`, `check` among them), run with `sweep.ps1 -Only <parts> -Prev <the last release's sweep folder>`; ADR 0024's counted rerun for a part red for the machine's sake; when the map answers `gate.wholeSweep`, normal | 2 h |
| **Urgent** | `./gradlew check` alone | 1.2 h |

**Which tier.** Normal at the end of a wave. A faster tier whenever the owner asks for the build sooner, or for a fix
to a published defect that loses data or blocks use; the coordinator picks the fastest tier that meets the time
the owner gives and says which in the announcement. A faster release is the standard answer to "I need it by then",
not an exception to argue.

**After a faster release.** The full closing sweep runs on the tag's commit the same day. A red there becomes a
task, and its fix ships as a follow-up release (any tier). The log entry of a faster release names its tier and
the parts run; the follow-up sweep's entry names the release it checks.

**The notes** say, in the known-limits block, "Fast release: checked on the parts these changes reach and from the
draft; the full checks follow." or "Urgent release: unit tests and the draft's install check only; the full checks
follow."

## Consequences

- A fix can reach the phone in about an hour from the last merge; what a faster tier skips is unchecked for a few
  hours, and a defect found then ships as a follow-up release.
- The `release` and `sweep` skills point here.

Rejected: no exception (the owner's flight-day fixes would miss the flight); a single quick tier (the owner asked
for three).

Prediction, check by 2027-02-01: at most one in four faster releases needs a follow-up release for a red in a part
it skipped.
