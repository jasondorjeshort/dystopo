**Test on the phone: a view of a downloaded area is drawn as fast as in the release before (T576).** It waits on the
owner because only the owner's phone can answer it: the emulator's times follow the PC's load. The prediction and what
follows from it: `docs/design/decisions/0089-one-kind-of-map-download.md` › Predictions, check by 2027-02-28 on the
owner's phone: a held z14 view shows its last tile within 0.2 s of the time the release before took. If not, SQLite is
measured on that phone.

Do: before you install the release, with a downloaded area on the phone, turn airplane mode on, zoom into the area until single trails show, swipe the app away, start the phone's screen recorder and open the app; do it three times. Install the release, open it once and wait until Offline maps shows no work under way, then do the same three times at the same place.
Expect: from the app's first frame to the last piece of the map, the new release takes at most 0.2 s longer (the middle one of the three). Tell the coordinator both times; keep the recordings to yourself when they show a private place.
Release: next alpha

Takes about ten minutes. When done: the coordinator deletes this file and records the two times under the prediction in
ADR 0089; when it is slower than that, SQLite is measured on that phone.
