# 0039. A git-guard refusal has three outcomes, weighed by a level the project chooses

Date: 2026-12-09
Status: accepted

Record: a proposal numbered 0039, its critic review (3 blocking, 8 serious, 5 minor; 15 accepted,
1 in part) and a finding on prior art for reviewable refusals, all kept in the base's workshop. The
owner answered the proposal's forks and added the levels on 2026-12-09. On 2026-12-11 the owner
settled what was left: the floor holds at every level (item 2), the setup question is approved
(sibling 10), the escalation message and its plain words are the owner's wording, and the floor
advice at `broad` names only the fix path (sibling 6). Tests, files, texts, the
level table, migration, cases, evidence and the build are in [the sibling](0039-outcomes-contract.md).

Supersedes in part [ADR 0018](0018-personal-data-never-leaves-the-machine.md) (who lifts a hit),
[ADR 0021](0021-guardrails-bound-damage.md) (item 2's push half: pushes stay the `pusher`'s),
[ADR 0035](0035-guard-refuses-what-runs-git.md) (item 3's read-only list, item 5's log fields) and
[ADR 0036](0036-scan-refuses-what-is-personal.md) (item 6's sentence that a listed identity is the
only pass). Amends [ADR 0006](0006-hook-policy-file.md) by one key. Builds ADR 0021 item 2's commit half and
item 3. Rewrites rows 4 to 9, 14 to 17, 19 and 20 and the deny-log paragraph of
[the hook specs](0002-hook-specs.md), and section 4 of [the scan's spec](0018-privacy-scan.md).

## Context

The owner, 2026-12-09: "When something is rejected we don't want it to be absolute or something we
have to work around; it should be something we analyze and decide on objectively." "There may be
room for 'absolute refusal', 'absolute acceptance and write it into the allowed list' and 'ask the
user'. But what we shouldn't have is the constant rejection." "The point of git-guard isn't to
reject good commits until a hoop is jumped through, it's to catch the (several times it's happened)
bad commits that just leak actual private data." On levels: "I think we should have ~3 tiers of
breadth vs security. Most broad allowance should always be agentic, least broad asks or rejects the
most. This can be asked of the user on setup." The owner had already ruled that an independent
agent, not the owner, lifts a false-positive privacy hit.

Evidence (sibling 12): on the current guard, 50 live refusals in about 2.3 days. Roles were 14 (12
of them commits), shared lines 11, rule 19 7, discarding commands 6, test config files 3, the
owner's own identity 3, and 6 others. One was a real catch, rule 13's `--no-verify`, and no push
refusal was a leak. A first count across all transcripts mixed in older guard versions and was
overstated. The scan lines that looked like large refusals were the owner's own terminal pushes.

Verified: the scan keys a lift so that a tracked `privacy.allow` literal is narrow only for `email`.
git feeds `pre-push` some refs it will reject anyway. `core.hooksPath` is unset in most clones
checked. ADR 0021 items 2 and 3 are accepted and unbuilt.

Prior art: tier by severity, with a small floor chosen by irreversibility; verify before judging;
allow the narrowest scope; give the judge a clean context, and let its first verdict bind.

Constraints: Node built-ins only (ADR 0013). The guard fails closed. A key an older guard does not
know makes the policy malformed. No floor rule may fall to another spelling of the same command.

## Decision

1. **The level.** A new policy key, `git.refusals`, takes `"broad"`, `"balanced"` or `"strict"`;
   unset, it reads `"balanced"`. The guard and the scan read it from the project's
   `.claude/hooks/policy.json`, and rule 20 scanning another repository reads that repository's
   key.
   - The owner is asked once: at `decant`, at `adopt-hatchery`, and at `update-from-hatchery` for a
     project with no value. Setup also writes the role keys the level implies.
   - `broad` settles every refusal outside the floor by an agent (a fact, a route or the judge) and
     never asks the owner. `strict` keeps today's refusals and makes every allowance the owner's.
   - Items 2 to 6 describe `balanced`. Sibling 1 gives every class at every level, and sibling 10
     gives the key, the setup and the question.
2. **Refuse: the floor.** No agent lifts these, at any level; the owner lifts them from a terminal.
   The fix path stays open to every agent, and at `broad` it is the only way the advice names.

   | Refused | Why |
   |---|---|
   | Rules 1 and 2 (force push, remote deletion) | Irreversible on the remote |
   | Rule 12 (history rewrite, `reflog expire` included) | Removes the recovery the other rules rest on |
   | Rules 13, 14 and 15 (`--no-verify`, hooks path, aliases) | Switch the checks off |
   | Rule 19 with ADR 0035's tests | Keeps the floor from falling to `$G` |
   | A `secret` hit | It must be rotated once pushed |
   | A never-list hit | The owner's own list |
   | A malformed policy | No rule can be read |

3. **Refuse: route.** The advice names who acts, in one step. Covers a push by anyone but the
   `pusher`, a remote URL change by a subagent, a stash drop, an integration outside
   `git.integrate`, a shared line whose company can change what the push sends, and a scan error.
4. **Accept by a fact.** The guard decides and logs (sibling 2):
   - (a) commits by any agent;
   - (b) a `fetch` with no `:` counts as read-only on a push line, where the three parts of sibling
     2(b) hold (its other words, its repository's fetch config, and what the push sends);
   - (c) company of `add`, `commit`, `commit-tree` or `tag` passes where the clone's hooks path holds
     the scan's `pre-push`;
   - (d) a discarding command passes where its target holds no work it would discard;
   - (e) a `config` read passes with an opaque argument;
   - (f) a literal test config file passes when it sets no hooks path, include or alias, where the
     four parts of sibling 2(f) hold (the scope it stands in for and the line included);
   - (g) an author, committer or tagger passes on a line of the owner's
     `~/.claude/privacy-identities.txt` that pairs that name and email with a prefix of the push's
     remote (sibling 3). That field's address then also passes, whole, anywhere in the same
     commit's message, and nowhere else; a listed identity's does the same in its own commit's
     message, at every level (the owner, 2026-12-12 and 2026-12-13; sibling 3).
5. **Accept into the allow list: the judge** (sibling 4 and 5). It takes `email`, `host` and `home`
   hits left after (g), in any mode; a hit in an author, committer or tagger field is never one
   of them, whatever its class (sibling 1 and 4.1). A fresh `reviewer`, pinned to Opus 5.5, is
   launched from `.claude/skills/commit/judge.md` and reads only `privacy-scan.js --json --context 3`
   (sibling 4.2). Per hit it writes `allow` with a reason code, `fix`, or `owner` to a
   machine-local file under
   `~/.claude/git-guard-verdicts/`. A `runner` applies the file with `privacy-scan.js --allow <file>`:
   a tracked literal for `email`, a machine-local fingerprint for `host` and `home`. The first
   verdict on a hit binds. An added `privacy.allow` line that no applied verdict names is itself a
   scan hit, for every caller.
6. **Ask the owner**, by one of two paths:
   - The escalation message (one per held push or judged text, sibling 6) lists the verdict file's
     hits that are left to the owner: an `owner` verdict, a second refusal on a judged hit, and at
     `strict` the judge's drafts. The owner replies `ok`, `fix` or `stop` per item; the coordinator
     records that on the hit as `lift`, `fix` or `keep`, and `--allow` applies a `lift`.
   - A `word` hit (this machine's names), the identities file, `privacy.identities`, the never
     list, the user allow file, and a `secret` the owner wants to keep take no such reply. The main
     session asks, and the answer is its own edit of the owner's file, or `--allow-owner` for a
     `privacy.allow` literal.
7. **The log** (sibling 7). Every line gains `outcome`. Pass lines carry the rule, the test,
   `session_id` and `tool_use_id`. `git-guard.js --explain '<command>'` prints a decision without
   running anything.
8. **The build.** Ten passes in sibling 8's order. In each, the harness cases come first (`GO`,
   `PJ`), then one writer, one review, one commit.

**The floor at `broad`.** The floor is absolute at every level (the owner, 2026-12-11): "always
agentic" covers every refusal outside it. Each floor item is irreversible or switches the scan off,
so a judge's error on one cannot be undone, and a judged `--no-verify` would skip the scan of
commits no judge read. The floor fired twice in 50 refusals. An agentic way on already exists: the
fix path, and `git.push.forceWithLease` for declared branches. The floor's tests stay as they are.
Only its advice differs at `broad`: it names the fix path and does not tell the agent to ask the
owner, who is never asked there (sibling 6).

Out of scope: retiring rule 19's tests, which needs its own record stating the bypass; ADR 0021
item 4, unbuilt for ADR 0036 item 6's reason; a pre-push test by ref; a judge for every refusal; a
model call in a hook.

Deferred, each with what revives it:
- Setting `core.hooksPath` per clone, which the owner is unsure about. The fitness line `HP1` only
  reports drift. It returns to the owner, per clone, when a terminal push from a clone without the
  hook is found to carry a hit; when (c) is withheld from 5 or more refusals in 30 days; or when a
  project with `.git/hooks` chains ours.
- The judge's facts fields, an allow-rate trigger and a per-session cap: when judge launches exceed
  2 a day over 30 days.

Migration (ADR 0013: the key, the agreement's commit and `privacy.allow` lines, the scan's options,
a log field) is in sibling 11.

## Consequences

- At `balanced`, about half the live refusals measured pass without an agent: (a), (b), (d), (f)
  and (g) cover 26 of 50. Judge launches are near zero. Whatever stays refused is irreversible,
  switches a check off, or names its route. Each project chooses its trade once.
- Costs: the guard does not shrink, since rule 19's tests remain as the largest class left. Commit
  discipline rests on the `commit` skill and the one review. A judged `host` or `home` lift holds on
  one machine. A wrong `allow` publishes a value, bounded by the narrow entry, the binding verdict
  and the tripwire. `broad` trades the owner's word for a judge's on `word` hits and identities.
  A floor refusal there names only the fix path: the owner can still run the command from a
  terminal, but agents are not told to ask. The key is written only after an update brings hooks
  that read it.
- To maintain: the level table, the read-only list, the dirty-tree tests, two owner files, the
  verdict format and the CLI. Supersede this record when rule 19 is retired, or when a prediction
  below fails.

Predictions (the trigger scan reads these):
- Prediction, check when each pass's commit is reviewed: every case denied before the pass and not
  listed as moved in sibling 9 is denied after it, GR14 and GW01 included.
- Prediction, check by 2027-03-09: on a machine in daily use at `balanced`, `git-guard.js --denials
  --days 30` counts fewer than 10 live refusals a day (about 20 in the evidence).
- Prediction, check by 2027-03-09: fewer than 2 judge launches a day on average, and no judged
  `allow` later found personal.
- Prediction, check by 2027-06-09: no report of lost work or a leak through item 4 or a judged
  `allow`.
