---
date: 2026-12-07
kind: chore
---

# ADR 0052's month-of-green prediction is due, and the record cannot measure it

The triage scan of 2026-12-07 found the prediction in
`docs/design/decisions/0052-a-home-hosted-public-instance-of-the-server.md` line 51
("check by 2026-12-01: the site has run a month with `status.ps1` green on each check and no per-client
limit needed") past its date with no Outcome.

Evidence read: not measurable from the repository. `tools/site/status.ps1` prints its checks and keeps
no log under the repo; `docs/findings/` holds no site status finding after the T199 merge (2026-11-01);
`docs/HANDOFF.md` and `docs/TASKS.md` still list the site's first setup under the owner's pending actions
("The home site (wave 25, T199 merged 2026-11-01)": the elevated `install.ps1` run, the router forward,
then `status.ps1`), so nothing shows the site was ever installed and running for a month. The only
`/stats` reads in the tree are the soak's (`tools/server-soak.ps1`, `docs/SERVER.md`), which are on the
development server, not the site. No per-client limit was added (`docs/SERVER.md`: "there is no
per-client quota beyond the token").

Plan: a Sonnet-class chore, read-only on code, that asks no one. Deliverable: an Outcome on line 51
dated 2026-12-07 reading "not measurable: the record holds no `status.ps1` output after the T199 merge
and the owner's setup action is still listed as pending; no per-client limit was added", and a
`Question:` to the coordinator in the chore's report, not a file: whether the owner has run the site
(if yes, the owner's `status.ps1` runs are the evidence and the prediction's date moves one month from
the first green run; if no, the date moves to the day the owner confirms the install). Out of scope:
running `status.ps1` or any server.
Scan 2026-12-11: still due, still no Outcome. The evidence lives outside the repo: the owner's `tools/site/status.ps1` runs on the home site after the install, and the live site's history (its `/stats` upstream counts and uptime since the owner's first run). The chore writes the Outcome only from that evidence; until the coordinator brings it, the line stays open and the `Question:` of this Plan goes to the owner with the next report.
