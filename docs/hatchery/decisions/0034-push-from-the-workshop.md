# 0034. The base is pushed from its workshop's sessions

Date: 2026-12-06
Status: accepted

Record: no proposal. ADR 0031 deferred two changes and said what follows them (its Deferred list;
the last sentence of the `change.md` paragraph in [its edits record](0031-template-edits.md),
section 3). Both are built, and this record applies that; it makes no new choice. Supersedes in
part [ADR 0031](0031-template-and-workshop.md): in the last sentence of item 10, the clause on
where this repository is pushed from, and the first Deferred entry (both changes, with its
"until then" clause). Item 2 says what stands.
How one workshop took this is that workshop's own record, and the numbers 0032 and 0033 are a
workshop's (ADR 0031, item 8: this directory may lack a number).

## Context

ADR 0031 kept the base's push in a session started in the base's own clone, for two reasons.
Guard rule 20 scanned a push of a nested repository under the union of the session repository's
privacy section and its own, so a workshop's lifts reached a push of the base; and the pusher's
checks read the session's repository. Both are changed:

- Commit `f037144`: rule 20 scans a nested repository that holds its own policy file under that
  file's privacy section alone, and refuses where that repository's policy cannot be established
  (the rule 20 row of [the hook specs](0002-hook-specs.md); [the scan's spec](0018-privacy-scan.md),
  section 4; harness cases `PV48`).
- Commit `249a3dd`: the pusher's section "Another repository", the `commit` skill's brief for it,
  and step 9 of `.claude/skills/workshop/change.md`, which now reads as the edits record said it
  would.

Item 10 of ADR 0031 tied the same stop-gap to a second condition: the never file per clone being
"built and filled". The hazard of a push from a workshop session was the union: names refused for
the whole machine need entries in a workshop's `allow`, which the union carried into a push of
the base (ADR 0031, "Not taken", last sentence). `f037144` removed the union, so whether that
file is filled no longer bears on where the push runs, only on the reviewer's reading (item 2).
The Deferred list and the edits record already tie the stop-gap to the two changes alone, and the
shipped `change.md` follows them.

Not observed at this record's date: a push made this way. `249a3dd` itself went out from a
session in the clone, as it had to: a workshop's installed guard and pusher take a change only at
its update. The first is meant to be the push of the commit that carries this record.

## Decision

1. **Where the push runs.** The base is pushed from a session rooted in its workshop, by a fresh
   pusher, as step 9 of `.claude/skills/workshop/change.md` reads: the brief `Push main of
   hatchery (a repository of its own). ...` of the `commit` skill; the base's own check list,
   scripts and policy, run inside `hatchery/`; the single call
   `git -C hatchery push origin <checked-sha>:refs/heads/main`. No session is started in the
   base's clone for a push. No main session pushes the base.
2. **What stands of ADR 0031.** Everything but the two texts named above, its other two Deferred
   entries included (a worktree of the template for a second writer; publishing a workshop's
   records). Of item 10's last sentence the other clause stands as written: until the never file
   of the clone is filled, the reviewer reads every commit of the base for names. It does not
   depend on where the push runs, since no scan knows a name that no list holds; and a name on
   one of item 7's three lines is the reviewer's alone in any case.
3. **What judges such a push, and whose copy it is.** The check list is the base's own
   `.claude/agents/pusher.md`, read from its working tree, so a change to the checks applies to
   the push that publishes it. The section "Another repository" with its floor, and the guard, are
   the workshop's installed copies, one update behind the base: a change to one of them governs
   from the first push after the workshop's update. The base's own pre-push hook scans as well,
   where its clone has `core.hooksPath` set. A change to a hook, the status line or
   `settings.json` is exercised through its seam before the push; its first live run is in the
   workshop, after the update, when it is already public.
4. **Lifts.** Nothing of a workshop's `privacy.allow` or `privacy.identities` reaches a push of
   the base. A lift for one is an entry in the base's own `.claude/hooks/policy.json`, a tracked
   file every decant starts from: a non-personal literal (ADR 0018), the owner's edit, and a
   reviewed commit of the base like any other. The limit of rule 20 is unchanged: a nested
   repository with no policy file is still scanned under the session's section.
5. **A push that does not go through.** A hit is fixed in the text and folded into the unpushed
   commit. A push that is blocked, or that a defect in the installed guard or pusher refuses, goes
   back to the owner to run the one line themselves (the agreement's Git section: "never route
   around the block"). When the pusher itself is the defect, its checks are not had; the base's
   own pre-push hook still scans that push. A session in the clone is not the way around it.

## Consequences

- One session carries a base change from its idea to the workshop's update, and a workshop's
  private lifts cannot reach a public push.
- Costs. A hook change is public before any session has run it live; its seam cases and the
  harness are all that stand in front. A defect in the installed guard's or pusher's handling of a
  nested push can block the push of its own fix, which then needs the owner's hand. A lift for a
  push of the base is public text.
- To maintain: the pusher's section, the `commit` skill's second brief, step 9, the cases `PV48`.
- Supersede when a workshop's records are published (ADR 0031's trigger), or the push moves again.

Predictions (the trigger scan reads these; superseding this ADR records each outcome first). ADR
0031's own stay on its lines; the one dated 2027-03-05 is decided by the first push made this way
and takes its outcome then.
- Prediction, check when the first push of the base from a workshop session is reported: it ran
  the base's own check list inside `hatchery/`, the guard allowed the push on a line of its own
  under the base's section, and the fetch showed the checked sha at `origin/main`.
- Prediction, check by 2027-06-05: no entry has been added to the base's `privacy.allow`, or each
  one is a non-personal literal with its own reviewed commit.
