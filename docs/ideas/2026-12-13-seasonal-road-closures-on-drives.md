---
date: 2026-12-13
kind: feature
---

# Seasonal road closures on drives

Source: coordinator (claude-opus-5-5), a release (v0.1.57-alpha); offered and accepted by the owner; not sanity-checked.

The drive caveat in `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/routing/Router.kt` tells the user
that drive routes "do not know turn restrictions, traffic or seasonal closures". A mountain pass gated for the winter
is routed over as if open, and that is the costliest wrong route the app gives: the driver finds the gate hours from
the alternative.

The idea: read OpenStreetMap's conditional access and seasonal tags on roads (date ranges such as a winter closure)
into the graph, and on a drive whose route uses such a road in its closed season, the card says so ("Closes for
winter: <road>, Nov to May") and offers the route around it, as T480's "Avoids" line does for bike and foot routes.
Lever: a correct answer for winter drives in the mountains.

The owner, 2026-12-13: "#4 would fit into a winter wave soon, perhaps."
