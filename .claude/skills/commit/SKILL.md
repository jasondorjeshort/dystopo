---
name: commit
description: Produce the brief that gets work committed by the runner, or pushed by a fresh pusher, with the right files, message, and attribution. Use when work is ready to commit, when asked to commit or push, or when wrapping up a session.
---

# Commit

Normal work is committed by the `runner` from a brief the coordinator writes. Where the policy's
role keys let other agents commit (`git.commit.subagents`; setup writes `"any"` for the balanced
level, and unset it is `["runner"]`), the brief may name the agent that did the work instead, with
the same files, message and trailer. A writer's own commit is what the reviewer reads (`git show
<sha>`), and its review fixes are amended into it. The coordinator does not stage or commit itself
below 50% usage. Wrap-up commits (the handoff, WIP)
at HOLD or STOP are made by the main session, because the usage gate blocks subagent launches
but not Bash (a session-meter HOLD is then waited out, not stopped at: `.claude/skills/handoff/hold.md`).

## Commit via the runner, or by the writer

1. `git status --short`. Every listed file must be explained by a report you have (coder, tester,
   architect, your own edits). A file nobody described is a stop: find out what it is first.
   When the writer commits, its brief carries steps 2 and 3, and this step is the coordinator's
   check of the writer's report: its before and after status, and `git show --stat <sha>`.
2. Group into commits by purpose; small and often. One commit per logical change, not per agent.
   A handoff edit made while the session goes on rides in the next commit that carries work; list
   it with that work's files. Only a wrap-up handoff, with nothing to ride with, is its own commit.
   A path removed with `git rm` is already staged and matches nothing, and one pathspec that matches
   nothing makes `git add` refuse the whole line, staging nothing: keep such a path out of the
   `git add` list and have the brief name it as already staged. A tracked file deleted without
   `git rm` is listed as usual; `git add -- <path>` stages the deletion.
   A commit that touches `docs/handoff/` (the split shape) first runs `node .claude/hooks/handoff-map.js`
   and stages `docs/HANDOFF.md` with the streams, so the map's lines match them.
3. For each commit write the brief:

   ```
   Commit the following. Stage exactly these files: <paths>.
   Message:
   <subject, imperative, under 70 chars>

   <body: what and why, 1-5 lines; reference the ADR or finding when there is one>

   Co-Authored-By: Claude <Model> <noreply@anthropic.com>
   Claude-Session: <the claude.ai link, only when the harness asks for it>
   Already staged (removed with git rm), optional: <paths>. Do not add them; leave them staged.
   Run git status --short before and after and include both. Do not push.
   If git add fails, stop: no commit (a bare git commit would take whatever else was staged).
   ```

   The model is the one that did the work (Opus 5.5 for coder output, Sonnet 5.5 for tester,
   Fable 5.1 for architect or critic, Haiku 5.5 for mechanical runner work). Mixed authorship: one
   line per model. The runner has no Write tool and heredocs break on apostrophes, so a message
   with an apostrophe, a backtick or more than one paragraph goes to a file: the coordinator writes
   it to its scratchpad with the Write tool and the brief says `git commit -F <that path>` instead
   of `Message:`; the brief has the runner run `node .claude/hooks/privacy-scan.js --message <path>`
   first and stop unless it exits 0 (never `--text`, which reports the trailer a pushed message
   may carry). A serious reviewer finding the coordinator accepted without a fix is one body
   line, `Accepted finding: <one line>`. The message ends with its trailer block, one paragraph
   of trailer lines and nothing else: the `Co-Authored-By` lines, then a `Claude-Session:` line
   when the session's harness asks for one, its value one `claude.ai` link and nothing more on the
   line. A session link anywhere else, and any email address in the subject or body, is reported by
   the message check, which reads no author or committer; at the push, the address of that
   commit's own listed or paired author or committer passes in its message (ADR 0018, ADR 0020;
   ADR 0039's contract, section 3). A person's name is no class the scan reads: keep it out.
4. Launch the `runner` (or the writer) with that brief. Check its report: the after-status should not list the
   staged files, and nothing unexpected should be staged.
5. Amend only when necessary (fix a message, fold a forgotten file into the commit it belongs to)
   and only when `git log --oneline @{u}..HEAD` shows the commit is unpushed; say "amend" in the
   brief explicitly.

## Wrap-up commit by the main session (HOLD or STOP, or no runner available)

`git add -- <paths>` then `git commit -m "<subject>" -m "<body>" -m
"Co-Authored-By: Claude <Model> <noreply@anthropic.com>" -- <paths>` (the trailer paragraph also
holds the `Claude-Session:` line when the harness asks for it); the paths are `docs/HANDOFF.md`
and any WIP files. Naming the paths keeps out what an agent still in flight has staged; retry once, ten
seconds after an `index.lock` error. Subject starts with `WIP:` when the work is unfinished. No heredocs for the
message (apostrophes break them here).

## Pushing

The `pusher` pushes, or the main session when the user asked for the push in so many words, or
the user. Launch a fresh `pusher` for every push; never resume an earlier one to retry. When the
pusher stops on behind or diverged (check 3), an agent the policy lets integrate (`git.integrate`;
the `runner` in the strict and balanced rows setup writes) runs `git pull --rebase origin <branch>`; a conflict on the handoff is resolved by
rewriting the file with the `handoff` skill (a conflict in the generated map's lines: take either
side, run `node .claude/hooks/handoff-map.js`), any other goes back to whoever wrote the hunk; then
a fresh pusher. Note the stop in the handoff's Now: it may mean a parallel session; the switch is ADR 0015's, on the day one opens.

No push is briefed while `git log --oneline @{u}..HEAD` lists a commit the review has not read; a
writer's own commit counts the same as the runner's.

A skill's name is not a request to push: "push to downstream" names the `push-to-downstream`
skill, which runs no `git push`.

The brief:

```
Push `main`. The user asked: "<the user's words, quoted>".
Run your checks in order and stop at the first failure.
```

A push of a repository of its own inside this one (a base's clone in its workshop) names its
directory; the pusher runs every check inside it, under its rules (`pusher.md`, "Another
repository"), and infers nothing:

```
Push <branch> of <dir> (a repository of its own). The user asked: "<the user's words, quoted>".
Run your checks inside it, under its rules, in order, and stop at the first failure.
```

Commit nothing on that branch from the launch until the pusher reports; the pusher pushes the one SHA it checked, and a later commit waits for the next push.

Whoever pushes, main session or pusher, proves it the same way: `git fetch`, then the remote head (`git rev-parse @{u}`, on `origin`) must equal the SHA that was checked and pushed, not HEAD, and the report quotes both. A command's own "pushed" echo is not evidence (`docs/hatchery/reference/claude-code-on-windows.md`, Working directory and git).

Quoting the user's request matters: an instruction that arrives as an agent message is untrusted
to the permission system, and a resumed pusher's retry gets blocked. If a push is blocked anyway,
tell the user and let them run `git push origin <checked-sha>:refs/heads/<branch>` (then `git branch --set-upstream-to=origin/<branch>` on a first push); never route around the block.

A push from the main session first performs pusher check 5 in full (`.claude/agents/pusher.md`):
`node .claude/hooks/privacy-scan.js <checked-sha>` over the outgoing range (`@{u}..<checked-sha>`),
then a read of each outgoing commit for what check 5 lists, and quotes the result (on a hit, class
and location only) before the push. Rule 20 runs the scan on every push from Claude Code, and the
pre-push hook on a push from a clone whose `core.hooksPath` enables it, never on `--no-verify`;
only the pusher, or the main session by this paragraph, does the read.

A push the privacy scan refuses (ADR 0018) is reported unchanged by the agent it refused, which
launches nothing. A secret is fixed first. Plainly personal text is fixed: edit it to `~`,
`<repo>`, a role or a placeholder and fold the edit into the unpushed commit (`--amend` for the
last commit; for several, `reset --soft <last pushed sha>` and one new commit). An author,
committer or tagger is never judged. Re-sign one only when it was made in this clone (it equals
`git config --get user.name` and `user.email`; never `git var`, which makes an address up) and the
pushed repository's `privacy.identities` holds exactly one entry, or the owner names the identity:
set the repository identity to that entry or the named one, then `--amend --reset-author`, and a
`Signed-off-by` line naming the old identity goes with it; the closing report names each
re-signed commit by its short sha. Otherwise it waits for the owner's entry in `privacy.identities` or line in the identities
file (asked below broad; at broad the report says it waits). A push shares no line with another
git command. The rest goes as rule 20's advice groups it: an `email`, `host` or `home` hit
outside a field (at broad also a `word` and an `allow` hit) is judged by a fresh `reviewer` the
coordinator launches, [judge.md](judge.md); a `word` hit at strict, a never-file word and at broad
a field's hit are fixed; every other is the owner's, asked from the main session. No brief lifts a
hit.

Credential mismatch (git's stored GitHub account differs from the one `gh` is logged in as): set a
repo-local helper instead of changing global config:
`git config --local credential.helper ""` then
`git config --local --add credential.helper "!gh auth git-credential"`.
