---
name: pull-from-downstream
description: Base's workshop only: read what downstream projects send the base (carry-back branches, ideas titled For the base), land or decline a carry-back, file an idea. Runs no git pull. Use only in a repository that holds the base's clone at hatchery/; anywhere else its first step stops.
---

# Pull from downstream

What the downstream projects send the base, read from its workshop (ADR 0037, item 1): the
carry-back queue (ADR 0019) and the ideas the projects leave to the base (ADR 0028), with the
landing, the declining and the filing in `land.md`. A downstream project is one that takes the
base; how the set is found is `.claude/skills/workshop/downstream.md`. The name says the direction
only: this skill runs no `git pull` and merges nothing. It ships to every project and runs in a
workshop only.

## The gate

First, in Bash from the session root:

```
[ -e hatchery/.git ] && ! git -C hatchery remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" hatchery/docs/design/decisions/
```

On failure print `pull-from-downstream: no base checkout at hatchery/; this skill runs only in a
base's workshop` and stop.

## The queue

1. The resolver: the block of `.claude/skills/workshop/downstream.md`, its first line written out
   as `ROWS='<scratchpad>/downstream-rows.tsv'; CLONE=1`. Its lines go in the report.
2. The listings, in Bash from the root, with the same `ROWS`:

```
ROWS='<scratchpad>/downstream-rows.tsv'
R=$(pwd); E=$(mktemp); B='^Hatchery base: [0-9a-f]{7,40}'
SP=$(awk -F'\t' '$1 == "tmp" { print $2; exit }' "$ROWS"); m=$(grep -c '^bad' "$ROWS")
out=$(while IFS=$'\t' read -r k e d r; do
  [ "$k" = ok ] || continue
  for f in "$d"/docs/design/decisions/*.md; do
    [ -f "$f" ] && grep -qE "$B" "$f" || continue
    grep -E "^\|" "$f" | grep -oE "carry-back/[a-z0-9-]+ at [0-9a-f]{7,40}" | while read -r cell; do
      hit=$(git -C hatchery log main --format='%x01%H %s%n%b' --grep="$cell" | C="$cell" awk '
        BEGIN { split(ENVIRON["C"], c, " ") }
        index($0, "\001") == 1 { h = substr($0, 2, 40); if (substr($0, 43) ~ /^Carry-back( declined)?:/) { print substr($0, 2); exit } next }
        { sub(/[ \t\r]+$/, ""); n = split($0, w, " ") }
        n == 5 && w[1] == "Carry-back:" && w[3] == c[1] && w[4] == "at" && index(w[5], c[3]) == 1 && length(w[5]) == 40 && w[5] ~ /^[0-9a-f]+$/ { print h " Carry-back: (body)"; exit }')
      case "$hit" in
        *" Carry-back declined:"*) s=declined ;;
        *" Carry-back:"*) s="landed ${hit:0:7}" ;;
        *) s=pending ;;
      esac
      echo "carry-back: ${e#../} $cell: $s"
    done
  done
done < "$ROWS")
[ -n "$out" ] && echo "$out"; echo "carry-back: $(printf '%s\n' "$out" | grep -c ': pending$') pending, $m not read"
F=$(git -C hatchery log main --format='%x01%h%n%B' | awk 'index($0, "\001") == 1 { h = substr($0, 2); next } /^Base-idea: / { sub(/[ \t\r]+$/, ""); print h "\t" $0 }')
out=$(while IFS=$'\t' read -r k e d r; do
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
done < "$ROWS" | awk '{ k = $0; sub(/ \(.*$/, "", k); if (!s[k]++) print }'); rm -f "$E"
[ -n "$out" ] && echo "$out"; echo "base-idea: $(printf '%s\n' "$out" | grep -c ': pending (') pending, $((m + $(printf '%s\n' "$out" | grep -cE ': (unreadable \(|listing failed: )'))) not read"
if printf '%s\n' "$out" | grep -qE ': pending \(((https?|ssh|git|file)://|[A-Za-z0-9][A-Za-z0-9._-]*@)'; then echo "downstream-list: clones kept in $SP (<line>-<repo> each) for the pending ideas above"; elif [ -n "$SP" ] && [ -d "$SP" ]; then rm -rf "$SP"; fi
```

The report carries every line of both blocks and the two count lines. `m` is the number of `bad`
rows, each a list entry or a directory beside the workshop that the resolver did not read
(`downstream.md`, what a printed line means); each counts under `not read` on both count lines.

- `downstream-list: clones kept in <dir>` comes last, only when a project reached by URL has a
  pending idea: its checkout is `<dir>/<line>-<repo>` (`old<line>-<repo>` for a line of the old
  file), which is where the coordinator reads the idea's text. Otherwise the block removes that
  directory itself. It is the one directory the resolver made with `mktemp -d`, read from its `tmp`
  row, and nothing else is ever removed; a kept one stays until the machine clears its temporary
  files.
- `carry-back:` lines classify every `Carry-back` cell of the form `carry-back/<slug> at <sha7>` by
  the base's `main` (`git -C hatchery log main`), newest commit first: `landed <sha7>` for a commit
  whose subject starts `Carry-back:`, or whose body holds the whole line `Carry-back: <repo>
  carry-back/<slug> at <sha40>` for that cell (a change answered another way, `workshop` skill,
  `change.md` step 7); `declined` for a subject starting `Carry-back declined:`. The coordinator puts each pending one in the
  handoff's Next as a landing brief (`land.md`). A repository reached through two checkouts (two
  clones, or a clone and its URL) prints its cells once for each.
- `base-idea:` lines are the live files titled `For the base: ` (ADR 0028), read with the base's
  reader; the coordinator files each pending one (`land.md`, "Filing a downstream project's idea").
  `filed` is the whole `Base-idea:` line found as written in a commit on the base's `main`, compared
  as a string and never as a pattern. A line `unreadable` (the reader gave the file's `block` as
  `?`) or `listing failed` (the reader's first error line follows) is a file or a queue this pass
  did not read, counted under `not read`. The reader's warnings about a project's other files are
  that project's and are not printed. Two clones of one repository list a file once.

The pending migration rows are the status pass's (`push-to-downstream` skill).

## Files

- `land.md`: landing or declining a carry-back, and filing a downstream project's idea.
- The resolver and the list: `.claude/skills/workshop/downstream.md`.
