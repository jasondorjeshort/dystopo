---
date: 2026-11-20
kind: feature
related: [docs/ideas/2026-11-19-the-horizon-view-beside-the-map-view.md]
---

# Fewer or more peak names on the Horizon view

T309 chose the rim's names by a score and a density rule (`HorizonLabels` in `shared`, the weights and the 4° x sqrt(n/5) spacing as named constants); the weights are first guesses, and its research found no app that publishes its own, and apps that differ in how many names they show (the Horizon view idea's research lines). By ADR 0044 that split calls for a setting with a researched default.

Wanted: a Fewer / Normal / More control on the Horizon view (a synced setting, its row, help text and a debug route), scaling the density gap and the score cut-off together; Normal is today's rule. It also gives the owner a way to tune the rim on real skylines before the defaults are settled.

The owner, 2026-11-20: "Record them all. We'll triage and sanity check later."

Came up again: 2026-12-08, the owner (claude-opus-5-5), on the stable naming rule's fewer names where dense: "we want a second setting that can up the density of names. But less names at the same level of overlap is acceptable."

Plan: built in the same pass as `2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md` (its Plan holds this setting's scope: one key for the Panorama and the Horizon view over the new rule, since this file's former `gapDeg` scaling goes with the old rule); that pass deletes this file.
