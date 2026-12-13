---
date: 2026-12-13
kind: bug
related: [2026-11-19-check-my-compass-beside-check-my-gps.md]
---

# The Horizon's heading and the Panorama's attitude remap landscape with opposite signs

Source: a read-only audit (claude-sonnet-5-5) for the coordinator, wave 58 planning, 2026-12-13, closing the idea
"The Panorama's heading can be far off where the Horizon view's points right" (the owner, 2026-12-02), which this
replaces; not checked on a phone.

The two views read the same rotation vector and apply the declination once each. In ordinary upright use they agree.
They disagree on the landscape remap. `HeadingSensor` (`androidApp/.../app/nav/NavDevice.kt` around :142-147) takes
ROTATION_90 as screen-top = -x and ROTATION_270 as +x. `PhoneAttitude.axes` (`shared/.../horizon/PhoneAttitude.kt`
around :86-89) takes 90 as up = +x and 270 as up = -x. Both cannot be right.

When the phone is upright, the screen-top's horizontal part is near zero, so the Horizon's heading is still right. When
the phone is flat or tilted well back in landscape, the Horizon's heading can be off by up to 180 degrees, while the
Panorama's forward direction (the back of the phone) stays right. This may be the owner's 2026-12-02 report with the
roles reversed.

Also from the audit:
- With no map fix yet, `declinationDeg` is null and both views use 0 (about 15 degrees at Rainier), with nothing on
  screen saying so. Pass 1 of ADR 0083 adds the debug fields that show it.
- `/agree`'s `unchecked.headingDeg` compares the two only in the upright pose.

To settle: on a phone, hold it flat and tilted back in landscape at ROTATION_90 and at ROTATION_270, and read the
Horizon's heading against a known bearing. Then correct whichever table is wrong, and pin it with a unit test of both
remaps on the same rotation vector.
