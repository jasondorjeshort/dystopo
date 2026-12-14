# Hatchery working agreement

Hatchery is the base itself; it has no provenance ADR and no departures.
Where work stands right now (coordinator state; subagents follow their brief, not this):

@docs/HANDOFF.md

## Phase

Design first. No application code until the design docs in `docs/design/` are written and agreed.

Branch: main

@.claude/agreement/this-agreement.md
@.claude/agreement/where-things-live.md
@.claude/agreement/delegation.md
@.claude/agreement/debug-interface.md
@.claude/agreement/major-decisions.md
@.claude/agreement/usage-gating.md
@.claude/agreement/model-routing.md
@.claude/agreement/one-review.md
@.claude/agreement/git.md
@.claude/agreement/licensing.md

## Project rules

Test command: `node .claude/hooks/test-hooks.js` (about 25 minutes; wait at least 40 before calling it hung)
