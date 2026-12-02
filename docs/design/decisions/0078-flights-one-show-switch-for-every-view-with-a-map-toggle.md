# 0078. Flights: one show switch for every view, with a toggle on the map

Date: 2026-12-02
Status: accepted

Record: the owner's answers of 2026-12-02 (below); supersedes ADR 0068's "one show key per view" for flights only (its data switch, and "a hidden view stops asking", stand; other overlays keep a key per view until the owner says otherwise).

## Context

The owner, 2026-12-02: "Toggling show flights (settings->map options) doesn't update the button." Asked which button: "The literal button on the settings page didn't update when clicked." Asked whether the map's and the sky views' flight switches should stay separate (ADR 0068 made `mapFlights` and `horizonFlights` two synced keys): "There's a 'download flights' and 'show flights layer' that are two options. The first one is needed for the second but maybe they could be merged. All the view can share the display option, except there's no way to toggle it on the map view."

A read-only audit of every setting shown in two places (2026-12-02) found: the Show flights row reads its value under `SettingsUi.revision`, bumped from a worker thread (`MapOptionsSection.kt`), where other rows post the bump to the main thread; `POST /settings` and `POST /aircraft?map=` bump no revision; the Online detail row keeps a one-time `remember` copy; no map control shows or flips `mapFlights`.

## Decision

1. **One show key for flights** in every view (map, Horizon, Panorama, List): `mapFlights` and `horizonFlights` become one synced key; the migration keeps "on" if either was on (alpha data rule, ADR 0033). The sky views' Flights chip and the Settings row flip the same value.
2. **A Flights toggle on the map**, among the map's controls, shown while Flight tracking (the data switch) is on; it flips the shared show key.
3. **The data switch stays separate, joined at the edges:** turning Show on while Flight tracking is off turns tracking on (with its existing notice of data use); turning tracking off hides flights everywhere. Whether to merge the two into one switch is left as a question in the task's report, with a recommendation (the owner's "maybe").
4. **Settings rows are live.** Every apply path (a tap, `POST /settings`, a route that sets a key) bumps `SettingsUi.revision` on the main thread; no row keeps a one-time copy of a setting (`onlineDetail`'s row included).
5. **A sweep step for mirrors**: for each setting shown or changed in two places (the audit's table), flip it in Settings by taps and read the other place, then flip it there and read the Settings row; red on a mismatch.

## Consequences

One answer to "are flights shown"; the map gains a control (a new button on a busy screen: placed by the map's layout rule, ADR 0053). A user who wanted flights on the map but not in the sky (or the reverse) loses that; the owner chose sharing. The sweep gains a step that catches the next stale row.

- Prediction, check by 2027-01-15: no owner report of a flights switch or a Settings row not following a change.
