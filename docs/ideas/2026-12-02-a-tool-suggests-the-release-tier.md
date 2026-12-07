---
date: 2026-12-02
kind: chore
related: []
---

# A tool suggests the release tier from the parts reached, their run times and the deadline

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

On 2026-12-02 the owner needed a release by a departure; the tier (ADR 0076) and the finish time were judged by hand, and the fast sweep ran 25 minutes past its estimate. Wanted: `tools/sweep-parts.py` (a new flag) takes the range and a deadline, reads each gated part's past seconds from recent `summary.json` files, adds the tag build and the draft check, and prints per tier the expected finish and whether it meets the deadline. Outranks "Releases are getting very slow": it acts on the time instead of recording it.

Plan: one implementer (Opus-class). `tools/sweep-parts.py` gets `--tiers --deadline <local time> [--sweeps <n>]`
beside `--range`: for the range's gated parts (the existing `gate.parts` map, `tools/sweep-parts.json`) it reads each
part's `seconds` from `summary.json` of the last n (default 5) sweep folders in `out/`, takes the median and the
maximum, adds the tag build and the draft check (fixed figures kept in `sweep-parts.json`, measured from recent
release steps), and prints per ADR 0076 tier (normal, fast, urgent) the expected finish from now with a pessimistic
one from the maxima, and whether each meets the deadline; a part with no history is named and counted at the
slowest. Advice only, it picks nothing. Point `.claude/skills/release/SKILL.md`'s tier choice at it. Out of scope:
recording times (the related "Releases are getting very slow" idea). Verify: a test in `tools/test_sweep_parts.py` on
synthetic summaries (median, missing part, deadline met and missed), and one real run over the last release's range.
