---
date: 2026-11-22
kind: chore
---

# Recurrence across projects bubbles up to Hatchery (moonshot)

Source: coordinator (claude-opus-5-5), after the triage of 2026-11-22 (the second offer, after proposal 0065 and ADR 0065); offered and accepted by the owner; not sanity-checked. Moonshot.

A process idea that comes up in two projects built on Hatchery (this one and another sibling) reaches Hatchery by itself as one idea carrying both sources, ADR 0065's recurrence extended across repositories: the triage scan already reads siblings for carry-back cells, and could read their `Came up again:` and Source lines for process ideas.

Why carry it: the base learns from its siblings without anyone relaying by hand.

**What exists already (to be checked):** Triage step 2 reads siblings' carry-back cells; nothing reads their ideas.

Plan: the owner's A (2026-11-22): the coordinator files it for the base as an idea titled `For the base: ` (with the ADR 0065 recurrence rule it changes), the way this tree sends ideas to Hatchery, then deletes this file as moved in the same commit.
