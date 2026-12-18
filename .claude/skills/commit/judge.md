# The judge

A fresh `reviewer` rules on the hits of a privacy refusal that are not plainly personal, so the
owner is asked only about what the judge leaves to them (ADR 0039; the tests, files and texts are
its contract, `docs/hatchery/decisions/0039-outcomes-contract.md`, sections 1, 4 and 6). The level
is the pushed repository's `git.refusals` in `.claude/hooks/policy.json` (no key reads balanced).

## When

- Only the coordinator launches the judge. A refused agent reports the refusal unchanged and
  launches nothing.
- On a refused push, or a `--text` or `--message` refusal, whose hits include one the judge takes:
  - at every level an `email`, `host` or `home` hit that is not an author, committer or tagger
    field's;
  - at broad also a `word` hit and an `allow` hit.
- Never while a `secret` hit remains. It is fixed first; the judge is launched on the refusal that
  follows the fix, if one does. A judge beside a secret would rule on hits the fix removes, and
  the first verdict binds.
- Never for a field's hit, at any level (the owner's re-answer of 2026-12-14), and never for a
  refusal whose every hit is a field's. Below broad a field is the owner's: rule 20's fields-only
  advice, or its owner's clause beside other hits. At broad it is fixed: re-signed as the `commit`
  skill says, else it waits for the owner's entry in `privacy.identities` or line in the identities
  file, and the closing report says so. A `word` hit and an `allow` hit beside others are the
  owner's below broad (ADR 0039 item 6's second path); `session`, `transcript` and a never-file
  word are fixed at every level, as is `word` at strict.

## The brief

The template, with its four values and nothing added:

```
You are the judge. Follow .claude/skills/commit/judge.md, "The judge's steps", in place of a
review's reading and report.
Repository: <absolute path of the repository the refusal is for>
Checked: <the refs the push sends> | --text <file> | --message <file>
Remote: <the remote's name> | --no-remote | none
Today: <YYYY-MM-DD>
```

- `Checked` is every ref the refused line sends, as it names them, so the form reads each one's
  commits and each annotated tag's message and tagger: `main v1` for `git push origin main v1`;
  for a refspec `<src>:<dst>`, its source; `HEAD` when the line names none; for `--tags` or
  `--follow-tags`, each tag the push sends, by name.
- `Remote` is the remote the push goes to. The word after `push` when it is a remote's name
  (`origin`). When the line named none, the remote git picks: `git config --get
  branch.<branch>.pushRemote`, else `remote.pushDefault`, else `branch.<branch>.remote`, else
  `origin`. `--no-remote` when the line named a URL or a path. `none` for `--text` and
  `--message`.

## The judge's steps

1. Run the judge's form in the repository: `cd <repository> && node .claude/hooks/privacy-scan.js
   --json --context 3 --remote <remote> <refs>` (`--no-remote` in place of `--remote <remote>`
   when `Remote` is `--no-remote`), or `--text <file> --json --context 3`, or `--message <file>
   --json --context 3`. Read the form from the command's output; save it to no file (no
   redirect, no `tee`): a copy would hold match text. Read nothing else about the change.
   When the repository has no `.claude/hooks/privacy-scan.js`, or the command exits 2 with `read
   the arguments` and a usage line that does not name `--context` (a scan older than ADR 0039),
   end the run with this one line and write no file: `no judge's form in <repository>: its scan
   predates ADR 0039; fixed, or below broad the owner's`. Any other exit 2 is not an old scan: end
   the run reporting its error line, and write no file.
2. A `secret` hit in the form ends the run: write no file, and report that a secret hit remains.
3. Pass over, and list in the report with why:
   - a hit whose `judged` names a verdict file (name that file: the coordinator fills the owner's
     message for it from there);
   - a hit whose `never` is true (a never-file word: fixed, never judged);
   - `session` and `transcript` hits;
   - a field's hit (`field` set: an author, committer or tagger), at every level;
   - below broad, a `word` hit and an `allow` hit.
4. Rule on each other hit, one verdict each:
   - `allow`, with a reason: `placeholder`, `vendor-or-package`, `generated-fixture`, `public-name`,
     or `other` with a one-line note;
   - `fix`, with the replacement shape as its reason: `~`, `<repo>`, `role` or `delete`; for
     `role` the note names the role (for example "the owner");
   - `owner`, with `reason` null and a one-line note, for anything you are unsure of. At broad
     there is no `owner`: unsure is `fix`.

   The tests, by what the hit is:
   - `email`, `host`, `home`: from the context. `allow` only when the reason plainly fits; a
     person's address, a real machine's name and a real home path are `fix`.
   - A hit whose `withheld` is set: from its class, place and match alone, opening no file for
     it. Unsure is `owner` (at broad, `fix`).
   - A match that ends in `...` was clipped, and `--allow` refuses it: never `allow`.
   - A hit whose `ownName` is true holds this machine's user or computer name, which `--allow`
     refuses below broad: never `allow`. Rule `fix` when it is plainly personal, else `owner`.
   - At broad, a `word` hit: `allow` only where the context shows the word used as something other
     than this machine's name; else `fix`. No context is `fix`.
   - At broad, an `allow` hit: `allow` only an entry that plainly fits a reason code and is no
     person's address or name; else `fix`, and the entry leaves the commit.
   - At strict every verdict is a draft for the owner; rule as at balanced.
   - A note is one plain line the owner may be shown: it never holds the match, a name or an
     address.
5. Write the verdict file, `~/.claude/git-guard-verdicts/<repoId7>-<sha7|text>-<YYYYMMDD>-<n>.json`:
   the first seven characters of the form's `repoId`; the first seven of the commit the first
   checked ref names (`git -C <repository> rev-parse <ref>^{commit}`), or `text` for `--text` and
   `--message`; the brief's `Today:` (the local date) as `YYYYMMDD`; `<n>` the lowest number that
   leaves the name unused. Nothing else
   is written anywhere.

   ```
   { "t": "<now, ISO 8601 in UTC>", "repoId": "<the form's repoId>", "range": "<the checked refs>" | null,
     "file": "<the --text or --message file>" | null,
     "judge": { "agent": "reviewer", "model": "<your model>" },
     "hits": [ { "class", "where", "path", "line", "field", "person", "match", "matchHash",
                 "never", "ownName", "verdict", "reason", "note", "ownerRuling": null } ],
     "applied": null }
   ```

   `repoId` and each hit's `class`, `where`, `path`, `line`, `field`, `person`, `match`,
   `matchHash`, `never` and `ownName` are copied from the form as it prints them; work none of them
   out. Only the hits you ruled on go in the file.
6. Report per hit: class, place (`path:line`, the path, or the field), verdict, reason; then each
   hit you passed over, with why and, for a `judged` one, the file that names it; then the verdict
   file's name. Never quote a match.

## What follows

The coordinator reads the report, not the verdict file's matches.

- **Balanced.** Every `fix` is made first: the writer replaces the text with the verdict's shape
  and folds it into the unpushed commit. Then a `runner` runs `node .claude/hooks/privacy-scan.js
  --allow <verdict file> --dry-run`, then without `--dry-run`, in the repository. When `--allow`
  wrote `privacy.allow`, the runner commits `.claude/hooks/policy.json` alone, on top of the held
  commits, with a message that holds no match; the judge's verdict is that commit's review. Then a
  fresh `pusher` pushes. Each `owner` verdict, and each judged hit refused a second time, goes to
  the owner in one message (below).
- **Strict.** Nothing is applied before the owner rules. The message lists every hit the judge
  ruled on, its verdict as a suggestion (below); the coordinator writes each `ownerRuling` from the
  reply, and only then do the fixes, `--allow` and the commit follow as at balanced.
- **Broad.** There is no message. The fixes and `--allow` follow as at balanced; a hit the judge
  was unsure of, an entry `--allow` refuses and a judged hit refused a second time are fixed. A
  field's hit beside them is never judged: the `commit` skill's re-sign, when its test holds, else
  it waits for the owner's entry or line, and the closing report says so.
- **No judge's form** (step 1's line). The coordinator launches no second judge for that refusal.
  Each judged hit is fixed as at broad; below broad the owner may rule instead: after asking the
  user, the main session lifts it by the route that repository's scan has (`--allow-owner` where
  it has one, else an entry in its `privacy.allow`).

## The owner's message

One per held push or judged text, filled from the verdict file's hits left to the owner: an
`owner` verdict, a judged hit refused a second time, and at strict every draft. Nothing else the
owner is asked about goes in it. Verbatim:

```
Push paused: <k> items in <repo> may be personal.
  1. <place> — <what it looks like>. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: push it, and don't flag this text here again
  fix  — replace it, then push
  stop — leave it as it is; nothing is pushed while any item is on stop
The text itself is not repeated here. To see it, open the place named (a commit: git show <sha7>).
```

When the judge ran on a `--message` refusal and no push is held, verbatim:

```
Not committed yet: <k> items in the new commit message may be personal.
  1. <place> — <what it looks like>. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: commit it, and don't flag this text here again
  fix  — replace it, then commit
  stop — leave it as it is; nothing is committed while any item is on stop
The text itself is not repeated here. To see it, open the place named.
```

On a `--text` refusal, verbatim:

```
Not posted yet: <k> items in the <what it is> may be personal.
  1. <place> — <what it looks like>. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: post it, and don't flag this text here again
  fix  — replace it, then post
  stop — leave it as it is; nothing is posted while any item is on stop
The text itself is not repeated here. To see it, open the place named.
```

Filling it:
- `<k> items` reads `1 item` when there is one.
- `<repo>` is the repository's folder name.
- An item whose `ownName` is true takes the second line's form: it offers `fix` or `stop` only.
  Every other item takes the first line's form.
- `Checked by an agent: "<note>"` gives the verdict's note. At strict it reads `Suggested: ok.
  "<note>"` for an `allow` draft and `Suggested: fix. "<note>"` for a `fix` draft; an `owner`
  draft shows neither, and its line ends after `<what it looks like>.`
- `<place>`, from the hit's `where`, `path` and `line`:

  | The item is in | `<place>` |
  |---|---|
  | an added line of a file | `<path>:<line>` |
  | a pushed commit's message | commit `<sha7>`, message line `<n>` |
  | a tag's message | tag `<name>`, message line `<n>` |
  | an added file's name | the file name itself: `<path>` |
  | a message not yet committed (`--message`) | the new commit message, line `<n>` |
  | text about to be posted (`--text`, the place `<text>`) | the `<what it is>`, line `<n>` |

  For posted text the coordinator names what it is, for example a pull request comment.
- `<what it looks like>`, by class, never the class name and never the matched text:

  | Class | The owner reads |
  |---|---|
  | `email` | an email address |
  | `host` | a computer name |
  | `home` | a folder path with your user name |

The reply, per number or for "all", is written as the hit's `ownerRuling`: `{ "t", "answer",
"words" }`, the owner's reply as written in `words`. `ok` is `lift`, `fix` is `fix`, `stop` is
`keep`. Then: on `lift` a `runner` applies the file with `--allow`; on `fix` the writer replaces
the text and folds it into the unpushed commit; on `keep` the hit stays. Every lift and fix is
applied first, and the push is retried only when no item is `keep`. A lift `--allow` refuses is
reported to the owner and counts as `keep`.

An `ok` that arrives anyway for an item that offered `fix` or `stop` only (a reply of "all") is not
applied, and the owner is told: `Item <n> has your user or computer name in it, so it can't be
marked as not personal. Reply fix or stop. Nothing is pushed until you do.` In the not-yet
forms it ends `Nothing is committed until you do.` or `Nothing is posted until you do.`

The message gives no branch, remote, commit range, judge's model or verdict file path. Asked, the
coordinator gives the range, the model, the branch or the remote; for the matched text it gives the
verdict file's path and never repeats the match.
