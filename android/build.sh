#!/usr/bin/env bash
# Builds the Android app inside the Android SDK container (no SDK needed on this machine).
#   android/build.sh               -> debug APK
#   android/build.sh assembleRelease
#   android/build.sh install       -> debug APK, then adb install to the phone on USB
# The Gradle cache lives in the Docker volume fp-android-gradle so rebuilds are fast.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
image=ghcr.io/cirruslabs/android-sdk:36
gradle_ver=8.14.3
task="${1:-assembleDebug}"
install=0
[ "$task" = install ] && { task=assembleDebug; install=1; }

docker volume inspect fp-android-gradle >/dev/null 2>&1 || {
  docker volume create fp-android-gradle >/dev/null
  docker run --rm -v fp-android-gradle:/gradlehome "$image" chown "$(id -u):$(id -g)" /gradlehome
}

docker run --rm -u "$(id -u):$(id -g)" \
  -e HOME=/gradlehome -e GRADLE_USER_HOME=/gradlehome/.gradle \
  -v fp-android-gradle:/gradlehome -v "$here":/src -w /src "$image" bash -c "
    set -e
    G=/gradlehome/gradle-$gradle_ver
    if [ ! -x \$G/bin/gradle ]; then
      curl -sSL -o /tmp/g.zip https://services.gradle.org/distributions/gradle-$gradle_ver-bin.zip
      unzip -q /tmp/g.zip -d /gradlehome
    fi
    \$G/bin/gradle --no-daemon $task"

if [ "$install" = 1 ]; then
  adb install -r "$here/app/build/outputs/apk/debug/app-debug.apk"
fi
