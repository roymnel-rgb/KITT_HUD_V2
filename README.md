# KITT HUD V2

Version 2 of the Android HUD, built on the v1 (HUD_VERSION_7) engine and UI.
Package `com.kitt.hud`, applicationId `com.kitt.hud.v2` (installs alongside v1).

## Done in this drop
- **Porsche analogue cluster rebuilt** to match `docs/reference/PORSCHE_target.png`
  (chrome bezels, amber/orange ticks, red needles, centre MFD, side dials).
  Drawn in one Canvas in reference-image units. Live OBD-II data drives the needles and MFD.
- **OBD-II auto-connect at launch**: remembered adapter -> paired OBD adapters -> Bluetooth
  discovery sweep -> pair -> connect, retrying with backoff. Status shows as "LOOKING FOR ADAPTER".

## Notes
- Gear column on the cluster is decorative (standard OBD-II has no gear PID).
- Outside temperature is shown as intake air temperature.
- Pairing uses Android's PIN dialog (commonly 1234 or 0000).

## Roadmap
LED strip under the K.I.T.T. speedo, Valhalla offline routing + map matching,
lane guidance and POIs, ARCore Geospatial AR layer with offline fallback,
camera crop-zoom calibration.

## Build
CI: `.github/workflows/android-apk.yml` (unit tests + assembleDebug), or Android Studio.

## Offline navigation core (`engine/route`)
Pure Kotlin, JVM-tested (15 tests in `RouteEngineTest.kt`):
- `ValhallaProtocol`: builds `/route` and `/trace_attributes` requests, parses routes, maneuvers, turn lanes and speed limits.
- `ValhallaGateway`: the only seam to the native Valhalla engine (JSON in, JSON out). **Native binding not wired yet.**
- `RouteTracker`: on-device map matching against the route, off-route detection, arrival.
- `NavStateMapper`: converts progress into the existing `NavState` (lanes, distances, ETA).
- `ArProjector` / `ArRoutePlanner`: offline AR fallback (GPS + compass + pitch) with the left-anchored crop-zoom for the phone-mount obstruction.

## Still to do
Native Valhalla binding + regional tile download, ARCore Geospatial session, AR screen wiring, POIs, destination search.
