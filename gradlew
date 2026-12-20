#!/bin/sh
# Gradle wrapper launcher for Chess Overlay.
#
# Standard path: if gradle/wrapper/gradle-wrapper.jar is present, use it.
# This repository was uploaded through the GitHub web UI / API, which cannot
# carry the binary wrapper jar, so when the jar is absent this script
# bootstraps the pinned Gradle 8.7 distribution (SHA-256 verified) instead
# of failing. CI also regenerates the standard wrapper before building.
# AGP 8.5.2 requires Gradle 8.7+ on JDK 17; do not lower this version.
set -eu

APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
WRAPPER_JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi

if [ -f "$WRAPPER_JAR" ]; then
  exec "$JAVA" -jar "$WRAPPER_JAR" "$@"
fi

GRADLE_VERSION="8.7"
GRADLE_SHA256="544c35d6bd849ae8a5ed0bcea39ba677dc40f49df7d1835561582da2009b961d"
GRADLE_HOME_BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/manual"
GRADLE_HOME="$GRADLE_HOME_BASE/gradle-$GRADLE_VERSION"

if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
  mkdir -p "$GRADLE_HOME_BASE"
  TMP_ZIP="$(mktemp)"
  trap 'rm -f "$TMP_ZIP"' EXIT INT TERM
  echo "gradle-wrapper.jar tidak ada; mengunduh Gradle $GRADLE_VERSION..." >&2
  curl -L --fail --retry 3 -o "$TMP_ZIP" \
    "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
  echo "$GRADLE_SHA256  $TMP_ZIP" | sha256sum -c - >&2
  unzip -q -o "$TMP_ZIP" -d "$GRADLE_HOME_BASE"
fi

exec "$GRADLE_HOME/bin/gradle" "$@"
