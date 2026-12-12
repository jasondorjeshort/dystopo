---
date: 2026-12-02
kind: feature
related: []
---

# An offline position from cell towers, for the downloaded areas

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked. Moonshot.

After landing on 2026-12-02 the map had a network position while GPS had none; the network position needed a data connection. Wanted: an open cell-tower database (OpenCellID or Mozilla's former dataset; the licence must pass the registry, `sources.json`, and ODbL or CC-BY-SA terms checked against how the app stores it) cut to the downloaded areas, so the phone's serving and neighbouring cells give a coarse position offline, named as such under ADR 0077's one position. Anchor: `MapController.startDeviceLocation`. Outranks "A fix from the horizon": cheaper, and it works wherever the phone has signal bars.

Question: this is a new data source and a new data flow (a cell database stored on the phone), so is it wanted, and in what
shape? (a) a read-only survey first (recommended: the licences of OpenCellID and the Mozilla dataset's remains, whether
Android lets an app read the serving and neighbouring cells without the network provider, and the accuracy a coarse cell
fix gives, before a `sources.json` entry is written); (b) skip the survey and go to a proposal for the storage format and
the `sources.json` entry; (c) not now, left at rest (a data connection usually brings the network provider back anyway).

Answer: as recommended: a cheap read-only survey first (the owner, 2026-12-11).
