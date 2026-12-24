---
date: 2026-12-24
kind: feature
related: [2026-12-07-the-per-clone-privacy-never-file-for-places-no-local-config-lists.md]
---

# For the base: the shared private-names list is part of setup, and a project can decline it

Source: the owner, 2026-12-24, after choosing the list for this project's private places: "We'll also need to push usage of this file back to hatchery base."

`~/.claude/privacy-never.txt` already does the job: one file for every project on the machine, and the push scan refuses a
commit, message or file that holds one of its lines. Nobody is told. In the base at 22452c7e only decision records, the
scan's own comments and one of its notices name the file; no skill or README says how to use it. Here a second mechanism was
built, moved and undone in one afternoon before anyone noticed the list existed.

Wanted:
1. **Setup asks for it.** The `decant` and `adopt-hatchery` skills, where they write `privacy.identities`, tell the owner of
   the file: what belongs in it (places, people, names that must never be published), one per line, whole words in any
   case, typed by the owner in an editor and never in the chat. Setup says whether the file exists, and never prints it.
2. **One page that explains it** in the living docs: the machine's list, the per-clone list, the allow list, which wins, and
   that the check runs at push, not at commit.
3. **A project can decline the machine's list.** The owner: "I have some projects that don't use privacy but they can be
   configured just not to use it." No such setting exists: today a project skips the list only by not enabling the push
   hook, which also turns off the scan for emails, home paths and secrets. A key in the `privacy` section of
   `.claude/hooks/policy.json`, for instance, on by default.
4. **A project's own privacy check defers to it**, so that a project with one (this one's `tools/PrivacyCheck.java`) does not
   grow a second list of names.

Anchor: `.claude/hooks/privacy-scan.js` (`ownerList`), `.claude/hooks/policy.js` (the schema).

## Open

- Whether an agent may set the key of item 3. It weakens a guard, so it reads as the owner's alone, as `privacy.allow` is.
- Whether the scan should also run at commit, where a hit is cheaper to fix.
