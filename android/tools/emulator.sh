#!/usr/bin/env bash
# Headless Android emulator in Docker for testing the app (needs /dev/kvm).
#   tools/emulator.sh start            boot it headless (image: docker/emulator.Dockerfile)
#   tools/emulator.sh show             boot it in a window on this desktop (X11 / Xwayland)
#   tools/emulator.sh install          install app/build/outputs/apk/debug/app-debug.apk
#   tools/emulator.sh shot out.png     screenshot
#   tools/emulator.sh adb <args>       any adb command
#   tools/emulator.sh stop
# GPU=guest (default: draws everything) or swiftshader (faster, but MapLibre text and icons go missing).
# Inside the emulator the host machine is 10.0.2.2, so a test server on this computer's
# port 8790 is http://10.0.2.2:8790.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
name=fp-emu
export_port="-e ANDROID_ADB_SERVER_PORT=5039"
ex() { docker exec $export_port "$name" "$@"; }
case "${1:-}" in
  start|show)
    docker rm -f "$name" >/dev/null 2>&1 || true
    win="-no-window"; x11=()
    if [ "$1" = show ]; then
      # the desktop's X cookie, read-only: the window opens without loosening X access (no xhost)
      win=""; x11=(-e DISPLAY="${DISPLAY:-:0}" -e XAUTHORITY=/xauth -e QT_X11_NO_MITSHM=1
                   -v /tmp/.X11-unix:/tmp/.X11-unix:ro -v "${XAUTHORITY:-$HOME/.Xauthority}":/xauth:ro)
    fi
    docker run -d --name "$name" --device /dev/kvm --network host $export_port "${x11[@]}" \
      -v "$here/app/build/outputs/apk":/apk:ro fp-android-emulator \
      bash -c "emulator -avd test $win -no-audio -no-boot-anim -gpu ${GPU:-guest} -no-snapshot -camera-back none -camera-front none -memory 4096 -feature -Vulkan" >/dev/null
    ex adb wait-for-device
    until [ "$(ex adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 3; done
    ex adb shell settings put global window_animation_scale 0
    ex adb shell settings put global transition_animation_scale 0
    echo booted ;;
  install) ex adb install -r -g /apk/debug/app-debug.apk ;;
  shot) ex adb exec-out screencap -p > "${2:-shot.png}"; echo "${2:-shot.png}" ;;
  adb) shift; ex adb "$@" ;;
  stop) docker rm -f "$name" >/dev/null ;;
  *) sed -n 2,10p "$0"; exit 1 ;;
esac
