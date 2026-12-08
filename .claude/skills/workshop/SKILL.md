---
name: workshop
description: Base's workshop only: make a change to the Hatchery base from its workshop, from intake to the push and the update that follows. Use only in a repository that holds the base's clone at hatchery/; anywhere else its first step stops.
---

# Workshop

The base's side of the practice (ADR 0031, item 6, as ADR 0037 split it). A workshop is a repository of one's own that
holds the base's clone as an ignored `hatchery/` and has adopted the practice; what one is and what
lives there: `docs/hatchery/reference/workshop.md`. This skill ships to every project and runs in a
workshop only, as do its two companions: `pull-from-downstream`, what the downstream projects send
the base, and `push-to-downstream`, how far each is behind and the update prepared for it.

## The gate

First, in Bash from the session root:

```
[ -e hatchery/.git ] && ! git -C hatchery remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" hatchery/docs/design/decisions/
```

On failure print `workshop: no base checkout at hatchery/; this skill runs only in a base's
workshop` and stop.

## Set-up, once per workshop

- One PostToolUse entry in the workshop's own `.claude/settings.json` (a mixed file; the entry is
  the project's), beside the base's post-edit entry:

  ```
  {
    "matcher": "Write|Edit",
    "hooks": [{ "type": "command", "command": "node \"${CLAUDE_PROJECT_DIR:-.}/.claude/skills/workshop/post-edit-nested.js\"" }]
  }
  ```

  An edit under `hatchery/` is then checked by the base's own post-edit hook under the base's own
  policy, and an edit to the installed copy of a base file is flagged.
- `Test command:` in the workshop's `CLAUDE.md`: `node .claude/skills/workshop/check.js` (drift of
  the installed copy from the base line, no idea titled `For the base: `, the gate).
- A replacement section for `this-agreement.md`, `.claude/project/this-agreement.md` with its row in
  the departure table: the same text, with the sentence on a project's fix to a base-owned file
  saying that here such a fix is made in `hatchery/<path>`, never in the installed copy.

## The two copies

The workshop's `.claude/` and `docs/hatchery/` are its installed copy, at its base line, and govern
the session; the base's own files are under `hatchery/`. A search for the base's text names
`hatchery` as its path, since the workshop's ignore line hides it from a search of the root. A record
that arrived from the base keeps its paths as written and is read against `hatchery/<path>`; a new
record writes `hatchery/<path>` for a base file.

## What a workshop replaces in other skills

- `update-from-hatchery`, Report, and `brainstorm`, "After an update from the base": a defect or a
  candidate for the base is an ordinary idea in the workshop, never titled `For the base: `.
- `adr`, step 1: the base's records are written in `hatchery/docs/hatchery/decisions/`, never in the
  installed `docs/hatchery/`. A record promoted from a proposal takes the proposal's number; one with
  no proposal takes the highest across that directory and the workshop's `docs/design/proposals/`
  and `docs/design/decisions/`, plus one.
- `triage`, step 1: the scan also reads the Deferred items and `- Prediction, check` lines under
  `hatchery/docs/hatchery/decisions/` and the `FAIL` and `SKIP` lines of the base's harness
  (`cd hatchery && node .claude/hooks/test-hooks.js`).
- The pusher: `change.md`, the push step.

## Files

- `change.md`: the steps of a base change, intake to push and the update that follows.
- `downstream.md`: the resolver that finds the downstream projects, the machine's list, its add
  block and its move; the `pull-from-downstream` and `push-to-downstream` skills read its rows.
- `post-edit-nested.js` and `check.js`: the set-up's hook and test command.
