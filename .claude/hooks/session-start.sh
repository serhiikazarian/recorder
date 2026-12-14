#!/bin/bash
# Cloud sessions only: fetches the ktlint CLI that kotlin-style.py runs after each Kotlin edit. Gradle can't run
# here (dl.google.com is blocked), but this jar comes from Google's copy of Maven Central.
set -euo pipefail

if [ "${CLAUDE_CODE_REMOTE:-}" != "true" ]; then
  exit 0
fi

# The same version as ktlint { version } in app/build.gradle.kts; change both together, with the new jar's sha256.
VERSION=1.5.0
SHA256=a27854622198800f50971a049dcdba38f2105d47e7e7258786c7d28045c5735d
JAR="$HOME/.cache/ktlint/ktlint-cli-$VERSION-all.jar"
URL="https://maven-central.storage-download.googleapis.com/maven2/com/pinterest/ktlint/ktlint-cli/$VERSION/ktlint-cli-$VERSION-all.jar"

if echo "$SHA256  $JAR" | sha256sum --check --status 2>/dev/null; then
  exit 0
fi
mkdir -p "$(dirname "$JAR")"
curl -fsS --retry 3 -m 120 -o "$JAR.part" "$URL"
echo "$SHA256  $JAR.part" | sha256sum --check --status
mv "$JAR.part" "$JAR"
