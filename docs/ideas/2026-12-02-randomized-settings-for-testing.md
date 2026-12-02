---
date: 2026-12-02
kind: tooling
related: []
---

# Randomized settings, a debug route for testing unusual combinations

The owner, 2026-12-02: "a 'randomize settings' click could let me or an agent debug different combinations to see issues. Normally I'm on (mostly) all the same settings."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: feasible now: settings have one definition (ADR 0053), `GET /settings/layout` lists them, `POST /settings` sets them. Shape: a debug route such as `POST /settings/random?seed=` that logs the seed and can restore, run by a sweep part against the layout and crash checks (pairwise or random configuration testing). Not a user setting; never writes synced keys on the owner's own devices. Small.
