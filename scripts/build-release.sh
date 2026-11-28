#!/usr/bin/env bash
# Builds signed release APKs for VERSION and collects them in dist/.
# Called by semantic-release (prepare step); also usable by hand:
#   STILLWATER_KEYSTORE_FILE=... STILLWATER_KEYSTORE_PASSWORD=... STILLWATER_KEY_ALIAS=... \
#   STILLWATER_KEY_PASSWORD=... ./scripts/build-release.sh 1.4.0
set -euo pipefail
cd "$(dirname "$0")/.."

version="${1:?usage: build-release.sh <version>}"
if [[ -z "${STILLWATER_KEYSTORE_FILE:-}" || ! -f "${STILLWATER_KEYSTORE_FILE}" ]]; then
  echo "Release signing key missing (STILLWATER_KEYSTORE_FILE). Refusing to publish unsigned APKs." >&2
  exit 1
fi

echo "version=$version" > app/version.properties
./gradlew --no-daemon -q :app:assembleRelease -PappVersion="$version"

rm -rf dist && mkdir -p dist
for apk in app/build/outputs/apk/release/app-*-release.apk; do
  abi=$(basename "$apk" | sed -E 's/^app-(.*)-release\.apk$/\1/')
  cp "$apk" "dist/stillwater-$version-$abi.apk"
done
(cd dist && sha256sum ./*.apk | sed 's# \./# #' > SHA256SUMS.txt)
ls -l dist
