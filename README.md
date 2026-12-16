# KITT HUD V2

Version 2 of the Android HUD, built on the v1 (HUD_VERSION_7) engine and UI.
Package `com.kitt.hud`, applicationId `com.kitt.hud.v2` (installs alongside v1).

## Done in this drop
- **Porsche analogue cluster rebuilt** to match `docs/reference/PORSCHE_target.png`
  (chrome bezels, amber/orange ticks, red needles, centre MFD, side dials).
  Drawn in one Canvas in reference-image units. Live OBD-II data drives the needles and MFD.
- **OBD-II auto-connect at launch** uses the HUD_VERSION_7 Bluetooth Classic SPP connection.
  Pair the scanner in Android first and grant Nearby devices access. The app tries its saved
  scanner, then looks for a likely paired adapter if no address is saved. Select the scanner
  manually in LINK if necessary. Disconnect the older app before connecting V2.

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

## NAVIGATION screen (replaces AR NAVIGATION)
Search an address, street or place, preview the route, START. Routing runs on-device (Valhalla).
- **Map data:** build a regional `tiles.tar` with `tools/valhalla/build_tiles.sh <geofabrik .osm.pbf URL>`, then import it from the screen.
- **Search:** Photon (OpenStreetMap) when online; saved places and recents work offline.
- **AR:** ARCore Geospatial when installed and authorised, otherwise sensor AR (GPS + compass + pitch). Tap the AR chip to switch.
- **ARCore authorisation (free):** enable the *ARCore API* in a Google Cloud project, then create an *OAuth client ID* (type Android) with package `com.kitt.hud.v2` and the SHA-1 of `debug.keystore` (committed, so it is stable):
  `DE:F0:EC:54:86:3E:59:37:36:70:8B:E7:17:8C:BD:98:94:49:6F:FB`
  See https://developers.google.com/ar/develop/authorization?platform=android

## Still to do
Native Valhalla binding + regional tile download, ARCore Geospatial session, AR screen wiring, POIs, destination search.

## AR diagnostics and fallback

Tap the AR chip at the top of NAVIGATION to open **AR DIAGNOSTICS**: mode in use, ARCore availability,
camera/location permissions, session and camera tracking, Earth/authorization state (e.g.
`ERROR_NOT_AUTHORIZED`), horizontal/vertical/heading accuracy, VPS coverage, last error, package name,
registered vs installed signing SHA-1 (MATCH/MISMATCH), and live sensor heading/pitch/roll.

Arrows use ARCore Geospatial only while authorised, tracking and accurate (<=25 m, <=40 deg). Otherwise the
view stays on the ARCore camera and arrows are drawn from GPS + compass + pitch, with the reason shown.
CI verifies with `apksigner` that the built APK's SHA-1 equals the registered fingerprint.
