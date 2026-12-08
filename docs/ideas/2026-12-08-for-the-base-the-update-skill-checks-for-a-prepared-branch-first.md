---
date: 2026-12-08
kind: chore
---

# For the base: the update skill checks for a prepared `hatchery-update` branch before anything else

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

`.claude/skills/update-from-hatchery/SKILL.md` puts the prepared-branch paragraph (Staged, Stopped,
Prepared, Stale) inside step 2, after the fetch, and the project's older copy of the skill lacked it.
On 2026-12-08 an agent, briefed from that older copy, applied the update dc4c638..da09e2a fresh in the
main checkout while the base's workshop had already prepared the same update on `hatchery-update`:
the work was done twice, and the duplicate was found only when the owner asked about the branch.

What the base could take: make `git branch --list hatchery-update` the first precondition of step 1
(before the clean-tree check and the fetch), so a session on any copy of the skill sees a prepared
update before it starts a second one; and have the `handoff` skill's step-1 check (already in the
base) also print in the coordinator's resume, not only in Next.
