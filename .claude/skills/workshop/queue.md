# The sibling queue

The carry-back queue (ADR 0019) and the ideas the siblings leave to the base (ADR 0028), read from
the workshop's root once the gate of `SKILL.md` holds. One block, in Bash from the root, reads the
siblings: first the checkouts beside the workshop (a directory whose `docs/design/decisions/` holds
a base line; the workshop's own directory is skipped by its physical path), then the entries of
this machine's sibling list, `~/.claude/hatchery-siblings.txt` (ADR 0029). The list is outside
every repository. One entry per line: a directory, written from `~/` or `/`, or a clone URL
(`https://`, `ssh://`, `git://`, `file://` or `user@host:path`, with no password or token in it); a
blank line and a line that starts with `#` are skipped; a missing file is an empty list and prints
nothing. A line is data: it is never run, and one that is neither form, an option-like line
included, is reported and goes nowhere near git. A directory already read (beside the workshop, or
listed under two spellings) is read once. A URL is cloned shallow into a temporary directory at
every run, so it shows what is pushed and nothing newer.

```
R=$(pwd); RP=$(pwd -P); LIST="$HOME/.claude/hatchery-siblings.txt"; E=$(mktemp); SP=$(mktemp -d); B='^Hatchery base: [0-9a-f]{7,40}'
P='^(~/|/|[A-Za-z]:[\\/])'; U='^((https?|ssh|git|file)://[^-[:space:]][^[:space:]]*|[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9.-]*:[^[:space:]]+)$'; K='^(https?://[^/]*@|[a-z]+://[^/@]*:[^/@]*@)'
S=$({ for p in ../*/docs/design/decisions/; do [ -d "$p" ] && grep -rqE "$B" "$p" && printf 'beside\t-\t%s\n' "${p%/docs/design/decisions/}"; done
  [ -f "$LIST" ] && awk '{ sub(/\r$/, ""); gsub(/^[ \t]+|[ \t]+$/, "") } $0 != "" && $0 !~ /^#/ { print "list\t" NR "\t" $0 }' "$LIST"; } | while IFS=$'\t' read -r k n e; do
  w="sibling-list: line $n: $e: not read:"
  if [ "$k" = beside ]; then d=$e
  elif [[ $e =~ $K ]]; then printf 'bad\tsibling-list: line %s: not read: a URL with credentials in it; rewrite that line without them\n' "$n"; continue
  elif [[ $e =~ $P ]]; then d=$e; [[ $e == "~/"* ]] && d="$HOME/${e#\~/}"
  elif [[ $e =~ $U ]]; then
    [ -d "$SP" ] || { printf 'bad\t%s no temporary directory\n' "$w"; continue; }
    d="$SP/$n-$(basename -s .git -- "$e")"
    GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git clone -q --depth 1 -- "$e" "$d" 2>"$E" || { printf 'bad\t%s %s\n' "$w" "$(head -1 "$E")"; continue; }
  else printf 'bad\t%s neither a URL nor a path from / or ~/\n' "$w"; continue
  fi
  r=$(cd "$d" 2>/dev/null && pwd -P) || { printf 'bad\t%s no such directory\n' "$w"; continue; }
  [ "$r" = "$RP" ] && continue
  [ "$k" = beside ] || { [ -d "$d/docs/design/decisions" ] && grep -rqE "$B" "$d/docs/design/decisions/"; } || { printf 'bad\t%s no base line under docs/design/decisions, so not a sibling\n' "$w"; continue; }
  printf 'ok\t%s\t%s\t%s\n' "$e" "$d" "$r"
done | awk -F'\t' '$1 != "ok" || !seen[$4]++')
bad=$(printf '%s\n' "$S" | awk -F'\t' '$1 == "bad" { print $2 }'); m=$(printf '%s\n' "$S" | grep -c '^bad')
[ -n "$bad" ] && echo "$bad"
out=$(printf '%s\n' "$S" | while IFS=$'\t' read -r k e d r; do
  [ "$k" = ok ] || continue
  for f in "$d"/docs/design/decisions/*.md; do
    [ -f "$f" ] && grep -qE "$B" "$f" || continue
    grep -E "^\|" "$f" | grep -oE "carry-back/[a-z0-9-]+ at [0-9a-f]{7,40}" | while read -r cell; do
      hit=$(git -C hatchery log main --format="%H %s" --grep="$cell" | grep -E "^[0-9a-f]{40} Carry-back( declined)?:" | head -1)
      case "$hit" in
        *" Carry-back declined:"*) s=declined ;;
        *" Carry-back:"*) s="landed ${hit:0:7}" ;;
        *) s=pending ;;
      esac
      echo "carry-back: ${e#../} $cell: $s"
    done
  done
done)
[ -n "$out" ] && echo "$out"; echo "carry-back: $(printf '%s\n' "$out" | grep -c ': pending$') pending, $m not read"
F=$(git -C hatchery log main --format='%x01%h%n%B' | awk 'index($0, "\001") == 1 { h = substr($0, 2); next } /^Base-idea: / { sub(/[ \t\r]+$/, ""); print h "\t" $0 }')
out=$(printf '%s\n' "$S" | while IFS=$'\t' read -r k e d r; do
  [ "$k" = ok ] && [ -d "$d/docs/ideas" ] || continue
  u=$(git -C "$d" remote get-url origin 2>/dev/null); repo=$(basename -s .git -- "${u:-$r}")
  j=$(cd "$d" && node "$R/hatchery/.claude/hooks/queue-list.js" ideas --json 2>"$E") || echo "base-idea: $repo: listing failed: $(head -1 "$E") ($e)"
  [ -n "$j" ] || continue
  printf '%s' "$j" | node -e '
  let rows; try { rows = JSON.parse(require("fs").readFileSync(0, "utf8")); } catch (e) { console.log("failed -"); rows = []; }
  for (const r of rows) if (String(r.title).startsWith("For the base: ") && (r.block === "untriaged" || r.block === "?")) console.log((r.block === "?" ? "unreadable " : "live ") + r.file);
  ' | while read -r s f; do
    case "$s" in
      failed) echo "base-idea: $repo: listing failed: not JSON ($e)" ;;
      unreadable) echo "base-idea: $repo $f: unreadable ($e)" ;;
      *) hit=$(printf '%s\n' "$F" | L="Base-idea: $repo docs/ideas/$f" awk -F'\t' '($2 "") == ENVIRON["L"] { print $1; exit }')
         echo "base-idea: $repo $f: ${hit:+filed }${hit:-pending} ($e)" ;;
    esac
  done
done | awk '{ k = $0; sub(/ \(.*$/, "", k); if (!s[k]++) print }'); rm -f "$E"
[ -n "$out" ] && echo "$out"; echo "base-idea: $(printf '%s\n' "$out" | grep -c ': pending (') pending, $((m + $(printf '%s\n' "$out" | grep -cE ': (unreadable \(|listing failed: )'))) not read"
if printf '%s\n' "$out" | grep -qE ': pending \(((https?|ssh|git|file)://|[A-Za-z0-9][A-Za-z0-9._-]*@)'; then echo "sibling-list: clones kept in $SP (<line>-<repo> each) for the pending ideas above"; elif [ -d "$SP" ]; then rm -rf "$SP"; fi
```

The report carries every line and the two count lines.

- `sibling-list: line <n>: ...: not read: <reason>` is a list entry this pass did not read, by the
  list's line number: no such directory; no base line under `docs/design/decisions/` (a wrong
  directory, a wrong or empty repository, a sibling not migrated yet); a clone that failed (git's
  first error line follows); a line that is neither a URL nor a path; a URL with credentials in it,
  which is never printed. Each counts under `not read` on both count lines, so `0 pending` is never
  read as nothing to do while that count is not 0. The coordinator asks the owner whether the entry
  is corrected or removed; no pass removes one.
- `sibling-list: clones kept in <dir>` comes last, only when a URL sibling has a pending idea: its
  checkout is `<dir>/<line>-<repo>`, which is where the coordinator reads the idea's text.
  Otherwise the block removes that directory itself. It is the one directory the block made with
  `mktemp -d` before it read the list, and nothing else is ever removed; a kept one stays until the
  machine clears its temporary files.
- `carry-back:` lines classify every `Carry-back` cell of the form `carry-back/<slug> at <sha7>` by
  the base's `main` (`git -C hatchery log main`); the coordinator puts each pending one in the
  handoff's Next as a landing brief (`land.md`). A repository reached through two checkouts (two
  clones, or a clone and its URL) prints its cells once for each.
- `base-idea:` lines are the live files titled `For the base: ` (ADR 0028), read with the base's
  reader; the coordinator files each pending one (`land.md`, "Filing a sibling's idea"). `filed`
  is the whole `Base-idea:` line found as written in a commit on the base's `main`, compared as a
  string and never as a pattern. A line `unreadable` (the reader gave the file's `block` as `?`) or
  `listing failed` (the reader's first error line follows) is a file or a queue this pass did not
  read, counted under `not read`. The reader's warnings about a sibling's other files are that
  sibling's and are not printed. Two clones of one repository list a file once.

A sibling is named as it was found: its directory name or `../<dir>` beside the workshop, else its
line of the list. A tracked file (the handoff) takes the `~/` form or `<repo>`, never a URL or a
path with a user segment (`.claude/rules/docs.md`, Personal data).

The pass also reports the pending migration rows: for each row of a Migration table under
`hatchery/docs/hatchery/decisions/` that names a tree and is not redacted (`adr` skill, Redact),
and for each tree it names, whether the row's Check, or its stated end state, holds in that tree's
checkout as the block above found it, one line each: `migration: <record> <tree>: holds`,
`migration: <record> <tree>: does not hold (<what>)`, or `migration: <record> <tree>: no checkout`.
A row that holds for every tree it names is ready for its redaction, which an ADR authorises by
file and lines; the coordinator puts it in the handoff's Next.

Only the coordinator adds or removes a list entry, and only from the owner's sentence naming that
sibling by directory or URL, said once. A subagent never writes the file, and nobody adds an entry
from a path it came across. A directory goes in from `~/` where it is under the home directory; a
URL goes in without any `user:password@` or token part. The coordinator adds with this block, the
entry written between the single quotes; it refuses what the block above would not read, and it
never rewrites a line that is already there:

```
e='<the directory, from ~/ or /, or the URL>'; L="$HOME/.claude/hatchery-siblings.txt"; ok=""
P='^(~/|/|[A-Za-z]:[\\/])'; U='^((https?|ssh|git|file)://[^-[:space:]][^[:space:]]*|[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9.-]*:[^[:space:]]+)$'; K='^(https?://[^/]*@|[a-z]+://[^/@]*:[^/@]*@)'
[[ $e =~ $P ]] && ok=1; [[ $e =~ $U ]] && ok=1
if [[ $e =~ $K ]]; then echo "sibling-list: refused: a URL with credentials in it; name it without them"; false
elif [ -z "$ok" ]; then echo "sibling-list: $e: refused: neither a URL nor a path from / or ~/"; false
elif [ -f "$L" ] && tr -d '\r' < "$L" | grep -qxF -- "$e"; then echo "sibling-list: $e: already listed"
else
  [ -f "$L" ] || printf '%s\n' "# Sibling checkouts the base's triage reads besides those beside its own. One directory or clone URL per line." > "$L"
  [ -s "$L" ] && [ -n "$(tail -c1 "$L")" ] && printf '\n' >> "$L"
  printf '%s\n' "$e" >> "$L" && echo "sibling-list: $e: added" || { echo "sibling-list: $e: NOT added: the list could not be written (the error is above)"; false; }
fi
```

A project's coordinator adds its own checkout the same way (`brainstorm` skill, the closing line of
the offer after an update). A sibling that is neither beside the workshop nor on the list is not
seen.
