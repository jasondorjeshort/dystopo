---
date: 2026-11-15
kind: feature
---

# Energy routing beyond fuel: can I get there and back on this charge

`routing/FuelModel.kt` (ADR 0063) already prices climb and credits descent for one model car. With a battery
capacity and regeneration in place of the capped descent credit, the same search answers offline what is hardest
to guess in the mountains: whether a car or an e-bike reaches the pass and returns on its charge, with the charge
left at the far end on the card. The owner, 2026-11-15: "Ooh cool."

## Open

- A moonshot: the model needs a vehicle (mass, battery, efficiency) the user enters, and an honest error band.
- Negative edge costs under regeneration: the search needs the standard potential shift; research first (ADR 0044).
- E-bike first may be the nearer case (rider power is the unknown).

2026-11-16, the owner (who took it for recorded already; it is this file): yes, and "It implies a new driving mode
though "electric/hybrid"". So the vehicle is a choice the user makes beside Plan drives for, not a hidden model. A
hybrid is the nearer half: the fuel model with braking and descent earning some energy back, where
`routing/FuelModel.kt` and the speed profile give braking nothing; a battery car is the full one. The
coordinator's addition, a moonshot on top: the ground in reach drawn on the map as an area, there and back on this
charge, since the elevation model is what the project has that a road atlas has not. The question below (a vehicle
to check against) still stands.

Plan: a proposal (`proposal` skill, a critic, then an ADR) for the e-bike side, the owner's answer of 2026-11-21 (the owner has an e-bike to check against, not an electric car; after the speed profile, which T291 built). It starts from the survey above (Eisner, Funke and Storandt 2011 for the search; a figure per assist mode with an honest band, about 25 to 35 percent) and settles the inputs asked of the rider, the band shown, the wording that never promises arrival, and how the owner's own rides check it. Out of scope: cars.
