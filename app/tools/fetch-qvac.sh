#!/usr/bin/env bash
# Downloads the QVAC Kotlin SDK from its official GitHub release into app/.maven and checks it.
# It is not on Maven Central, and too large for this repository. Run once before the first build.
set -euo pipefail
version=0.28.0
sha256=889fd60ffa7325c7e266f7a538abb2baa14991f82119cd1b30ffb945f63158ec
cd "$(dirname "$0")/.."
target=.maven/qvac-$version
[ -d "$target" ] && { echo "QVAC $version is already here"; exit 0; }
mkdir -p .maven
zip=.maven/qvac-$version.zip
curl -fsSL --retry 3 -o "$zip" "https://github.com/tetherto/qvac/releases/download/sdk-v$version/qvac-sdk-android-$version-maven.zip"
echo "$sha256  $zip" | sha256sum -c -
rm -rf "$target.tmp"
mkdir "$target.tmp"
unzip -q "$zip" -d "$target.tmp"
mv "$target.tmp" "$target"
rm "$zip"
echo "QVAC $version is ready"
