# Flightplan Cockpit (Android)

The in-flight companion to the Flightplan server: a moving map with the FAA chart, your saved
routes, Stratux traffic and GPS, Nearest and Direct-To. Built for a phone in portrait. What it
should become is in [SPEC.md](SPEC.md).

**For situational awareness only.** It is not certified avionics and not a substitute for an
official briefing, current charts or looking outside.

## Build

Everything builds in Docker; nothing Android needs to be installed on this computer.

```bash
android/build.sh                 # debug APK → app/build/outputs/apk/debug/app-debug.apk
android/build.sh install         # build, then adb install to a phone on USB
android/build.sh testDebugUnitTest
```

The image is `ghcr.io/cirruslabs/android-sdk:36` (JDK 21, SDK 36). Gradle and its cache live in
the `fp-android-gradle` Docker volume, so rebuilds take seconds.

The chart style is the web app's, exported to JSON. After changing `web/src/lib/chart/style.ts`
or `palette.ts`, run:

```bash
~/.local/node/bin/node android/tools/export-style.mjs
```

## Put it on the phone

Either plug the phone in with USB debugging on and run `android/build.sh install`, or copy
`app-debug.apk` to the phone and open it (allow installing from that app once).

## First start

1. Server address: the one you open the web app at (through the Cloudflare tunnel), or
   `http://<container IP>:1826` on the home network.
2. Your web app password. The phone keeps the session (30 days of use), not the password.
3. It downloads your saved routes and the airport list (about 2 MB), and keeps both on the
   phone for flying offline. Chart tiles are cached as you look at them; region downloads
   for offline charts come in a later build.

## In the airplane

- Join the Stratux's Wi-Fi. GDL 90 on UDP port 4000 arrives by itself; the chip at the top says
  `STRATUX · GPS` when position and traffic come from it. Without it, the phone's GPS is used.
- **Routes**: tap a plan to fly it. The active leg sequences when you pass abeam a waypoint.
  *Route view* shows the whole route as a vertical strip with the airplane on it.
- **Nearest**: public airports nearest first, with D→ on every row. Tap an airport on the map for
  its card and Direct-To.
- **Declutter** cycles Garmin's levels: DCLTR-1 land data off, -2 land data and airspace off, -3
  only the flight plan (ownship and traffic always stay).
- **Traffic**: Garmin-style arrows (cyan = other / proximate, amber with a ring = advisory),
  relative altitude tags, spoken callouts, and a traffic page with range rings and options.
- **Settings → Demo mode** pretends to be a Stratux: it flies the active route with traffic around
  so you can try everything on the ground. The app shows `DEMO` while it runs.

## Test in an emulator

```bash
docker build -t fp-android-emulator -f android/docker/emulator.Dockerfile android/docker
android/tools/emulator.sh start && android/tools/emulator.sh install
android/tools/emulator.sh shot /tmp/shot.png
```

Unit tests cover the GDL 90 decoder (against the examples in the GDL 90 ICD), the .fpl parser,
leg sequencing and Direct-To, and the traffic threat logic.
