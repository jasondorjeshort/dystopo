---
date: 2026-12-07
kind: chore
---

# ADR 0049's partition-build prediction is due: C has merged

The triage scan of 2026-12-07 found the prediction in
`docs/design/decisions/0049-routing-graph-shipped-with-a-pack-and-built-by-partitions.md` line 91 ("check when C merges:
T149's z10 city pack builds by partitions on the 576 MB emulator heap with a measured peak growth under
200 MB, and the Rainier golden route is identical to the one-pass build's (2,953.3 m, +416.4 m, 223
points)") with its trigger met and no Outcome: T456 merged as b42ed25f on 2026-12-05 (the dated log in
`docs/PLANNING.md`, "T456 merged: ADR 0049 C").

Evidence read: the golden clause held. The log records the Rainier pack built by partitions
byte-identical to the one-pass build (312,356 bytes; Paradise to Panorama Point 2,953.3 m, +416.4 m, 223
points). The memory clause is not stated in the prediction's terms: the log gives the peak heap at
`-Xmx576m` as 302.7 MB at most and 28.9 MB median over the 3 degree box's 421 partitions, and the box
by partitions 53 s at 576 MB against one pass at 4.3 GB peak; it does not give a growth figure for T149's
z10 city pack. The chore reads T456's report and `devtool route --measure` output in the merge commit body
and decides: held if a growth under 200 MB is stated or derivable (the 302.7 MB peak includes the
baseline), otherwise held on the golden and the memory clause recorded as measured differently, with the
figures.

Plan: a Sonnet-class chore, read-only on code. Deliverable: an Outcome on line 91 dated 2026-12-07 with
the evidence above and its verdict; a failed clause also gets a finding. Out of scope: code changes.
