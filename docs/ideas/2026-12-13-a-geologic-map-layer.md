---
date: 2026-12-13
kind: feature
related: [2026-12-05-historical-usgs-topo-maps-on-a-slider.md, 2026-12-07-rockfall-runout-below-cliffs.md, 2026-12-07-a-paragraph-per-peak-offline.md]
---

# A geologic map layer: tap the ground and read the rock and its age

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked. Moonshot.

The owner, 2026-12-13, on the offer: one of the two the owner called "particularly interesting".

The idea: a layer of the geologic map under or over the topographic one, and a line on the tap card with the rock
unit, its type and its age ("granodiorite, Miocene"); faults as lines. In the Panorama a named unit could colour
the hillside it crops out on.

Source to survey: the US Geological Survey's State Geologic Map Compilation (one seamless vector map of the
conterminous US at state-map scale, a federal work) and its National Geologic Map Database for larger scales;
abroad, the national surveys and OneGeology, each with its own licence. The `sources.json` entry comes first
(`shared/src/commonMain/resources/sources.json`), licence and attribution confirmed. Why carry it: it explains the
ground a hiker stands on, and rock type is an input the rockfall and scramble ideas lack.

## Open
- Vector polygons in a pack of their own (size per state) or raster tiles; the legend, since each state's map has
  its own unit names and colours.
- Scale honesty: a state-scale contact is hundreds of metres off at trail zooms; how the layer says so.
- Whether it is one more toggle or a map style of its own.

Question: build the geologic layer as the second user of the polygon overlay pack that the land-status proposal
designs (`2026-12-13-land-status-as-a-layer.md`, its Plan), rather than running a proposal of its own now? Recommended:
yes, second. Both are public-domain US polygon sets drawn as an overlay with a line on the tap card, so one pack format
serves both, and the geologic layer adds the harder parts (a legend per state, scale honesty at trail zooms) that are
cheaper to solve once the format exists.
Answer:
