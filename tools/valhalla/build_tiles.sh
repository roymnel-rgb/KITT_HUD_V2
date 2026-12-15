#!/usr/bin/env bash
# Builds a Valhalla tile extract (tiles.tar) for one region, for the KITT HUD NAVIGATION screen.
# Needs Docker and a few GB of free disk. Run on a PC, not on the phone.
#
#   ./build_tiles.sh https://download.geofabrik.de/north-america/us/georgia-latest.osm.pbf
#
# Then copy tiles.tar to the phone at:
#   Android/data/com.kitt.hud.v2/files/valhalla/tiles.tar
# or tap "OFFLINE MAP DATA NOT INSTALLED" on the NAVIGATION screen and pick the file.
set -euo pipefail
PBF_URL="${1:?usage: build_tiles.sh <osm.pbf URL from download.geofabrik.de>}"
WORK="$(pwd)/valhalla_work"
mkdir -p "$WORK"
cd "$WORK"
[ -f region.osm.pbf ] || curl -L --fail -o region.osm.pbf "$PBF_URL"

docker run --rm -v "$WORK":/data --entrypoint /bin/bash ghcr.io/valhalla/valhalla:latest -c '
set -euo pipefail
cd /data
mkdir -p valhalla_tiles
valhalla_build_config \
  --mjolnir-tile-dir /data/valhalla_tiles \
  --mjolnir-tile-extract /data/tiles.tar \
  --mjolnir-timezone /data/valhalla_tiles/timezones.sqlite \
  --mjolnir-admin /data/valhalla_tiles/admins.sqlite > valhalla.json
valhalla_build_timezones > valhalla_tiles/timezones.sqlite
valhalla_build_tiles -c valhalla.json region.osm.pbf
if command -v valhalla_build_extract >/dev/null 2>&1; then
  valhalla_build_extract -c valhalla.json -v
else
  find valhalla_tiles -type f -name "*.gph" | sort -n | tar -cf tiles.tar --no-recursion -T -
fi
'
echo "Done: $WORK/tiles.tar ($(du -h "$WORK/tiles.tar" | cut -f1))"
