---
date: 2026-12-04
kind: feature
related: [2026-12-02-panorama-camera-mode-with-a-take-picture-button.md, 2026-11-14-a-shared-map-picture-carries-its-place.md]
---

# A picture button on every view: saved to the gallery and copied for pasting

Priority: **high** (the owner, 2026-12-04).

The owner, 2026-12-04: "I'd like a take picture/ screenshot button. This might just be the screenshot but widgets on top can be ignored. That applies to normal pano, presumably map and horizon as well. Saved to gallery and the chipboard should get it for a paste to share. Unless it's supposed to be a share button directly, but I think that's less useful."

Wanted: one button on the Panorama (with or without the camera), the map and the Horizon view that takes the view's picture without the controls on top (the view's own drawing: terrain, lines, names, marks), saves it to the phone's gallery, and puts it on the clipboard so it can be pasted into a message. A share sheet is the owner's second choice, not the first. The camera mode's take-picture button is the same button with the camera frame under the overlay. Open: whether the place and time go into the picture's metadata or a caption (the shared-map-picture idea); the gallery album's name; the storage permission flow on older Android versions.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaScreen.kt`, the map and Horizon screens, and the debug `/screenshot` route (it already renders a view to a PNG).

Plan: one implementer (Opus-class), one pass: a shared capture helper plus a button on the Panorama, the Horizon view and the map. Capture the view's own drawing without the controls (a bitmap of the drawing layer, as the debug `/screenshot` route does for the map: `mode=window` draws the overlays, this one must not); save to the gallery by MediaStore (no storage permission on API 29 and up; the minimum SDK decides the older path) in an album named "Dystopo"; put the same image on the clipboard as a content URI through the existing `FileProvider`. Files: `androidApp/.../panorama/PanoramaScreen.kt`, the Horizon and map screens, a new capture file beside them, strings. No metadata or caption this pass (the shared-map-picture idea). Verify: a debug route that triggers it and reports the saved URI, size and the clipboard's MIME type, plus the PNG viewed to confirm no controls show; a unit test on the file naming. Out of scope: the camera frame (the camera mode's button uses this one) and a share sheet. Interacts: T468, T469 and T470 all touch `HorizonScreen.kt` (T470 adds a gear to every view), so launch after they merge; the button's place sits with the gear.
