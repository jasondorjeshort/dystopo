# Finding the downstream projects

The one place the set of downstream projects is found (ADR 0037, item 3): `pull-from-downstream`
and the status pass of `push-to-downstream` run the block below and read its rows; neither repeats
it. Run from the workshop's root once the gate holds.

A downstream project is a project that takes the base: its `docs/design/decisions/` holds a base
line. The block reads, first, the checkouts beside the workshop (a directory whose
`docs/design/decisions/` holds a base line; the workshop's own directory is skipped by its physical
path), then the entries of this machine's downstream list, `~/.claude/hatchery-downstream.txt`, and
of the list's old file, `~/.claude/hatchery-siblings.txt`, while that exists (ADR 0029, as ADR 0037
renamed it). The list is outside every repository. One entry per line: a directory, written from
`~/` or `/`, or a clone URL (`https://`, `ssh://`, `git://`, `file://` or `user@host:path`, with no
password or token in it); a blank line and a line that starts with `#` are skipped; a missing file
is an empty list and prints nothing. A line is data: it is never run, and one that is neither form,
an option-like line included, is reported and goes nowhere near git. An entry in both files, and a
directory already read (beside the workshop, or listed under two spellings), is read once. A linked
worktree beside the workshop (git's directory for it is not the one it shares) is no project of its
own: its main checkout is read instead, where that is beside the workshop or listed, and a `bad` row
names it where it is not; a worktree of the workshop is skipped like the workshop. A worktree the
owner listed by hand is read like any directory. With `CLONE=1` a URL is cloned shallow into a
temporary directory at every run, so it shows what is pushed and nothing newer; with `CLONE=0` it is
not cloned.

## The block

The caller writes out the two settings of the first line: `ROWS` a file in its scratchpad, and
`CLONE=1` (`pull-from-downstream`) or `CLONE=0` (the status pass of `push-to-downstream`). In Bash:

```
ROWS='<scratchpad>/downstream-rows.tsv'; CLONE=1
RP=$(pwd -P); LIST="$HOME/.claude/hatchery-downstream.txt"; OLD="$HOME/.claude/hatchery-siblings.txt"; E=$(mktemp); SP=""; B='^Hatchery base: [0-9a-f]{7,40}'
[ "$CLONE" = 1 ] && SP=$(mktemp -d)
P='^(~/|/|[A-Za-z]:[\\/])'; U='^((https?|ssh|git|file)://[^-[:space:]][^[:space:]]*|[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9.-]*:[^[:space:]]+)$'; K='^(https?://[^/]*@|[a-z]+://[^/@]*:[^/@]*@)'
{ for p in ../*/docs/design/decisions/; do [ -d "$p" ] && grep -rqE "$B" "$p" && printf 'beside\t-\t%s\n' "${p%/docs/design/decisions/}"; done
  for f in "$LIST" "$OLD"; do [ -f "$f" ] || continue; [ "$f" = "$OLD" ] && W='hatchery-siblings.txt line ' || W='line '
    W=$W awk '{ sub(/\r$/, ""); gsub(/^[ \t]+|[ \t]+$/, "") } $0 != "" && $0 !~ /^#/ { print "list\t" ENVIRON["W"] FNR "\t" $0 }' "$f"; done
} | awk -F'\t' '$1 != "list" || !seen[$3]++' | while IFS=$'\t' read -r k n e; do
  w="downstream-list: $n: $e: not read:"
  if [ "$k" = beside ]; then d=$e; w="downstream-list: $e: not read:"
  elif [[ $e =~ $K ]]; then printf 'bad\tdownstream-list: %s: not read: a URL with credentials in it; rewrite that line without them\n' "$n"; continue
  elif [[ $e =~ $P ]]; then d=$e; [[ $e == "~/"* ]] && d="$HOME/${e#\~/}"
  elif [[ $e =~ $U ]]; then
    [ "$CLONE" = 1 ] || { printf 'url\t%s\t%s\n' "$n" "$e"; continue; }
    [ -d "$SP" ] || { printf 'bad\t%s no temporary directory\n' "$w"; continue; }
    c=${n##* }; [[ $n == hatchery-siblings.txt* ]] && c="old$c"
    d="$SP/$c-$(basename -s .git -- "$e")"
    GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git clone -q --depth 1 -- "$e" "$d" 2>"$E" || { printf 'bad\t%s %s\n' "$w" "$(head -1 "$E")"; continue; }
  else printf 'bad\t%s neither a URL nor a path from / or ~/\n' "$w"; continue
  fi
  r=$(cd "$d" 2>/dev/null && pwd -P) || { printf 'bad\t%s no such directory\n' "$w"; continue; }
  [ "$r" = "$RP" ] && continue
  [ "$k" = beside ] || { [ -d "$d/docs/design/decisions" ] && grep -rqE "$B" "$d/docs/design/decisions/"; } || { printf 'bad\t%s no base line under docs/design/decisions, so not a downstream project\n' "$w"; continue; }
  if [ -f "$d/.git" ]; then
    g=$(git -C "$d" rev-parse --path-format=absolute --git-dir --git-common-dir 2>"$E") || { printf 'bad\t%s git cannot open it through its .git file; for a linked worktree whose main checkout was moved, on the owner'\''s word and in that checkout: git worktree repair %s (%s)\n' "$w" "$(printf '%q' "$r")" "$(head -1 "$E")"; continue; }
    c=${g#*$'\n'}
    if [ "$k" = beside ] && [ "${g%%$'\n'*}" != "$c" ]; then
      M=$(cd "${c%/.git}" && pwd -P); [ "$M" = "$RP" ] || printf 'wt\t%s\t%s\t%s\n' "$w" "$M" "$r"
      continue
    fi
  fi
  printf 'ok\t%s\t%s\t%s\n' "$e" "$d" "$r"
done | awk -F'\t' '$1 == "wt" { t[++n] = $2; main[n] = $3; self[n] = $4; next } $1 != "ok" || !seen[$4]++
  END { for (i = 1; i <= n; i++) if (!(main[i] in seen) && !(self[i] in seen)) print "bad\t" t[i] " a linked worktree of " main[i] ", which is not on the list or holds no base line" }' > "$ROWS"
[ -n "$SP" ] && [ -d "$SP" ] && printf 'tmp\t%s\n' "$SP" >> "$ROWS"; rm -f "$E"
awk -F'\t' '$1 == "bad" { print $2 }' "$ROWS"
[ ! -f "$OLD" ] || echo "downstream-list: hatchery-siblings.txt is still there; the coordinator runs the move"
```

It replaces `$ROWS`, prints each `bad` row's text and, while the old file exists, the reminder as
its last line, and prints nothing else. The rows, tab-separated, one per line:

- `ok`, entry, directory, physical path: a project to read, deduplicated by physical path, the
  first naming kept.
- `bad`, the line to print: an entry, or a directory beside the workshop, not read.
- `url`, where in the list, entry: only with `CLONE=0`, a URL entry, which is then not cloned. Where
  in the list reads `line <n>`, or `hatchery-siblings.txt line <n>` for the old file.
- `tmp`, directory: only with `CLONE=1`, once, the directory `mktemp -d` made for the clones. The
  listings of `pull-from-downstream` remove it at their end unless a project reached by URL has a
  pending idea, and remove nothing else.

What a printed line means:

- `downstream-list: line <n>: <entry>: not read: <reason>` is an entry of the list this pass did
  not read, by its line number; `downstream-list: hatchery-siblings.txt line <n>: ...` the same for
  the old file. The reasons: no such directory; no base line under `docs/design/decisions/` (a wrong
  directory, a wrong or empty repository, a project not migrated yet); a clone that failed (git's
  first error line follows); a line that is neither a URL nor a path; a URL with credentials in it,
  which is never printed; a `.git` file git cannot follow (git's first error line comes last). That
  is most often a linked worktree whose main checkout was moved: `git worktree repair <worktree
  path>`, run in the main checkout where it is now, by the owner or on the owner's word, relinks it.
  Where the main checkout is gone, or no longer has an entry for the worktree, there is nothing to
  relink, and what becomes of the directory is the owner's. Each counts under `not read`, so `0
  pending` is never read as nothing to do while that count is not 0. The coordinator asks the owner
  whether the entry is corrected or removed; no pass removes one.
- `downstream-list: ../<dir>: not read: <reason>` is a directory beside the workshop, counted the
  same: the broken link above, or `a linked worktree of <checkout>, which is not on the list or holds
  no base line`. For the second the coordinator asks the owner whether that checkout is listed. That
  line can also be printed though the main checkout is read, and then asks for nothing: where the
  checkout is a submodule or has a separate git directory (the line names the git directory), or is
  listed in another letter case than the disk's.
- `downstream-list: hatchery-siblings.txt is still there; the coordinator runs the move` is the
  reminder: the coordinator runs the move (below) in a call of its own.

A downstream project is named as it was found: its directory name or `../<dir>` beside the
workshop, else its line of the list. A tracked file (the handoff) takes the `~/` form or `<repo>`,
never a URL or a path with a user segment (`.claude/rules/docs.md`, Personal data).

## Adding an entry

Only the coordinator adds or removes a list entry, and only from the owner's sentence naming that
project by directory or URL, said once. A subagent never writes either file, and nobody adds an
entry from a path it came across. A directory goes in from `~/` where it is under the home
directory; a URL goes in without any `user:password@` or token part. Only the new file is ever
appended to. The coordinator adds with this block, the entry written between the single quotes; its
first lines are the move, and it refuses what the block above would not read and never rewrites a
line that is already there:

```
N="$HOME/.claude/hatchery-downstream.txt"; O="$HOME/.claude/hatchery-siblings.txt"; H="# Downstream checkouts the base's workshop reads besides those beside it. One directory or clone URL per line."
if [ -f "$O" ]; then n=0; ok=1
  if ! X=$(awk '{ sub(/\r$/, ""); gsub(/^[ \t]+|[ \t]+$/, "") } $0 != "" && $0 !~ /^#/' "$O"); then echo "downstream-list: NOT moved: hatchery-siblings.txt could not be read (the error is above)"; false
  else
    [ -f "$N" ] || printf '%s\n' "$H" > "$N" || ok=""
    [ -n "$ok" ] && [ -s "$N" ] && [ -n "$(tail -c1 "$N")" ] && { printf '\n' >> "$N" || ok=""; }
    while [ -n "$ok" ] && IFS= read -r x; do [ -n "$x" ] || continue; tr -d '\r' < "$N" | grep -qxF -- "$x" && continue; printf '%s\n' "$x" >> "$N" && n=$((n + 1)) || ok=""; done <<< "$X"
    if [ -n "$ok" ]; then rm -f -- "$O" && echo "downstream-list: moved $n entries from hatchery-siblings.txt"; else echo "downstream-list: NOT moved: the list could not be written (the error is above)"; false; fi
  fi
fi
e='<the directory, from ~/ or /, or the URL>'; ok=""
P='^(~/|/|[A-Za-z]:[\\/])'; U='^((https?|ssh|git|file)://[^-[:space:]][^[:space:]]*|[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9.-]*:[^[:space:]]+)$'; K='^(https?://[^/]*@|[a-z]+://[^/@]*:[^/@]*@)'
[[ $e =~ $P ]] && ok=1; [[ $e =~ $U ]] && ok=1
if [ -f "$O" ]; then echo "downstream-list: NOT added: hatchery-siblings.txt is still there (the move above did not finish)"; false
elif [[ $e =~ $K ]]; then echo "downstream-list: refused: a URL with credentials in it; name it without them"; false
elif [ -z "$ok" ]; then echo "downstream-list: $e: refused: neither a URL nor a path from / or ~/"; false
elif [ -f "$N" ] && tr -d '\r' < "$N" | grep -qxF -- "$e"; then echo "downstream-list: $e: already listed"
else
  [ -f "$N" ] || printf '%s\n' "$H" > "$N"
  [ -s "$N" ] && [ -n "$(tail -c1 "$N")" ] && printf '\n' >> "$N"
  printf '%s\n' "$e" >> "$N" && echo "downstream-list: $e: added" || { echo "downstream-list: $e: NOT added: the list could not be written (the error is above)"; false; }
fi
```

A project's coordinator adds its own checkout the same way (`brainstorm` skill, the closing line of
the offer after an update). A downstream project that is neither beside the workshop nor on the list
is not seen.

## The move

The list's old file, `~/.claude/hatchery-siblings.txt`, moves into the new one (ADR 0037, item 4).
The coordinator runs it, never a subagent: inside an add (the first lines of the add blocks here and
in the `brainstorm` skill), or alone when the block above printed its reminder. It adds no project
the owner did not name, so it needs no new sentence from the owner. Every line of the old file that
is not blank and does not start with `#`, trimmed as the reader trims it, and that the new file does
not already hold as a whole line, is appended to the new file (created with its first line when
missing; the owner's last line ended with a newline first when it lacks one). Lines are copied as
data and never printed. Only when the old file was read and every append succeeded is the old file
removed:

```
N="$HOME/.claude/hatchery-downstream.txt"; O="$HOME/.claude/hatchery-siblings.txt"; H="# Downstream checkouts the base's workshop reads besides those beside it. One directory or clone URL per line."
if [ -f "$O" ]; then n=0; ok=1
  if ! X=$(awk '{ sub(/\r$/, ""); gsub(/^[ \t]+|[ \t]+$/, "") } $0 != "" && $0 !~ /^#/' "$O"); then echo "downstream-list: NOT moved: hatchery-siblings.txt could not be read (the error is above)"; false
  else
    [ -f "$N" ] || printf '%s\n' "$H" > "$N" || ok=""
    [ -n "$ok" ] && [ -s "$N" ] && [ -n "$(tail -c1 "$N")" ] && { printf '\n' >> "$N" || ok=""; }
    while [ -n "$ok" ] && IFS= read -r x; do [ -n "$x" ] || continue; tr -d '\r' < "$N" | grep -qxF -- "$x" && continue; printf '%s\n' "$x" >> "$N" && n=$((n + 1)) || ok=""; done <<< "$X"
    if [ -n "$ok" ]; then rm -f -- "$O" && echo "downstream-list: moved $n entries from hatchery-siblings.txt"; else echo "downstream-list: NOT moved: the list could not be written (the error is above)"; false; fi
  fi
fi
```

`downstream-list: moved <n> entries from hatchery-siblings.txt`: the old file is gone; zero is a
count like any other. `downstream-list: NOT moved: hatchery-siblings.txt could not be read (the
error is above)` or `downstream-list: NOT moved: the list could not be written (the error is
above)`: the old file is kept and the block ends with a failing status; an add then refuses with
`downstream-list: NOT added: hatchery-siblings.txt is still there (the move above did not finish)`.
No old file: nothing is printed. A project on an older base that shares the machine says `not listed` until it updates,
though the new file lists it; its "list this checkout" makes the old file again with one line, which
the block above reads and the next move folds in. No entry is lost in either order.
