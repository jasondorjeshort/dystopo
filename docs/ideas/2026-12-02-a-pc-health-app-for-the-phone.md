---
date: 2026-12-02
kind: feature
related: []
---

# A PC health app for the phone (a separate app, not Dystopo)

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked. Moonshot.

The owner, on the offer: "PC health in phone honestly sounds like a different app. Something I've thought of before back in my overclock days." Recorded here until it has a home of its own. The idea: a page or app on the phone showing the PC's memory, page file and commit charge, running agents and emulators, with an alert before it runs out (the 128 GB PC ran out on 2026-12-02 while the owner travelled). A sub-idea, from the same offer's ninth line, which the owner folded in here ("#9 sounds interesting but I run coordinators out of so many folders it would be hard. At this as a sub idea for the pc health app though"): after a reboot, it lists the coordinator sessions that were running and in which folders, so each can be resumed from its handoff.

Question: where does the PC health app live? It is a separate product, not Dystopo's: it has no anchor in this tree
(no file, route or screen here), and a new data flow from the PC to the phone is the owner's call. (a) leave it at rest
here as a record, until it has a home (recommended: it is a moonshot outside the project, and the owner called it a
different app); (b) move it to its own repository and delete this file (the owner's decision, with the first sketch of
what it reads: memory, page file, commit charge, agents and emulators, the post-reboot session list); (c) a small
read-only script in `tools/` that prints the PC's memory and commit charge as JSON, as the first step, leaving the phone
side out.

Answer:
