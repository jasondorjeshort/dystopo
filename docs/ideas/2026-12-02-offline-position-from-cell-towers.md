---
date: 2026-12-02
kind: feature
related: []
---

# An offline position from cell towers, for the downloaded areas

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked. Moonshot.

After landing on 2026-12-02 the map had a network position while GPS had none; the network position needed a data connection. Wanted: an open cell-tower database (OpenCellID or Mozilla's former dataset; the licence must pass the registry, `sources.json`, and ODbL or CC-BY-SA terms checked against how the app stores it) cut to the downloaded areas, so the phone's serving and neighbouring cells give a coarse position offline, named as such under ADR 0077's one position. Anchor: `MapController.startDeviceLocation`. Outranks "A fix from the horizon": cheaper, and it works wherever the phone has signal bars.
