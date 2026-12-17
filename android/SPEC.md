# Flightplan for Android: spec

A cockpit moving-map app for the owner's Samsung S26 Ultra (with S Pen). It connects to the
Flightplan server, shows the routes planned there, and flies them with a Stratux for traffic
and weather. It is not a planner: no route building, no aircraft performance, no weight & balance.

Decided with the owner on 2026-12-13.

## Platform

- Native Kotlin + MapLibre Native (GPU map). Reads the server's PMTiles chart data.
- Phone, portrait only. The web app's side rail becomes a bottom bar.
- Built in Docker: `android/build.sh` (image `ghcr.io/cirruslabs/android-sdk:35`, JDK 21,
  SDK/build-tools 36, Gradle cache in the `fp-android-gradle` volume).
- Signs in to the server with the account password, same as the web UI (session cookie).
  No pairing code.

## Bottom bar

Routes · Layers · Weather · Traffic · Briefing · Notepad · Tools.
Also on the bar or rail edge: Nearest, Declutter, Night mode, Settings (Settings lowest,
Night mode above it, Declutter above that). The logo and menu sit top left.

## Map

- Base maps: the current one (OpenFreeMap vector) **plus** a new Garmin-style topo option built
  without OSM (hillshaded elevation, FAA data, USGS/Census water and places). Pick in Layers.
- FAA VFR charts, every airport searchable with airport info, and geo-referenced taxiways
  when zoomed in (no separate airport diagrams needed).
- Airspace and restricted layers mostly stay on.
- **All route and course lines are magenta.**
- Measure tool (like the web ruler).
- Instrument strip at the top: GS, Track, GPS Alt, next WPT, DIS, ETE, ETA at destination,
  local and UTC time.
- **Declutter**: three levels exactly as Garmin defines them (to be looked up and matched),
  with the background on/off choices per item (airports etc.).
- **Night mode**: Jeppesen-style inverted charts: black background, white text and lines,
  colors kept readable. Dark UI to match.
- No terrain radar (owner skipped it).

## Routes

- Read-only list of the routes saved on the server, cached for offline.
- Import a Garmin `.fpl` file.
- Direct-To (any airport/waypoint) and Nearest. Otherwise routes can't be edited in the app.
- Full-screen vertical route view: where the aircraft is now in the route and where it is
  headed next.

## Position and Stratux

- Owner's Stratux has: GPS, 1090 + 978 radios. No AHRS, no baro.
- Use Stratux GPS when connected, the phone's GPS otherwise.
- GDL90 over Wi-Fi (UDP 4000) for ownship and traffic; the Stratux web socket / JSON for
  weather text and station lists where GDL90 lacks it.

## Traffic

- Stylish Garmin-like chevrons on the map, threat colored, relative altitude tag and trend.
- Voice callouts ("Traffic, 2 o'clock, 2 miles, high") plus visual alerts.
- A separate Traffic tab: radar-style view centered on ownship, with settings for what each
  target shows (altitude relative/absolute, speed, callsign, vertical trend, filters).

## Weather tab

1. Top: the weather for your position as last pulled from online, with its time: METAR raw
   and in plain English.
2. Below: ADS-B (FIS-B) weather from the Stratux, every station it has received. Tap a
   station for a full-screen page with all its weather, translated to plain English.
3. Online and ADS-B weather can both be shown on the map. Official products only, as
   published (owner rule: never synthesize forecasts).

## Briefing tab

Short cockpit version for the selected route, including the **go / no-go call** from the
server: departure and destination METAR/TAF, TFRs and NOTAMs along the route, frequencies.

## Notepad

S Pen scratchpad (draw/write pages, ATIS / clearance templates).

## Tools tab (under Notepad)

- Fuel calculator.
- Time: UTC and local.

## Downloads, Tracks and Points tabs (0.2.0)
- Downloads: chart pack on the phone, latest TFR/SIGMET, and satellite or base-map areas picked as this view, around me or along a route, with a zoom range and size estimate.
- Layers: Satellite base map (USGS imagery), aircraft icon size slider (0.5-4x).
- Tracks: record (manual or automatic above 40 kt), GPX export, push to and pull from the server, import GPX/KML/CSV, replay with speed 1-120x and scrubber.
- US sections (in Downloads): the US in 2 x 4 degree boxes (about 120 x 180 NM, `/api/mobile/sections`). One tap keeps a box: every airport's page (the scraped AFD data), diagram, departures, arrivals, minimums, optionally the approach plates (off for a plane with no GPS), and the base map to zoom 12 for taxiways. The FAA Chart Supplement PDFs are not downloaded.
- Points: custom waypoints and landing strips (to scale, by heading and length); long-press the map to drop one.

## Charts and plates

- Geo-referenced approach plates drawn on the moving map, from the start. FAA plates have no
  geo-reference data, so it is computed on the server from the fixes on each plate.

## Offline

- Download by region/state in Settings, refreshed on Wi-Fi each 28-day cycle.
- Everything the app needs comes from the owner's server.

## Order of work

Android app first. The web app / server / desktop audit comes after, and the server only
changes where the app needs it (chart regions, plates, endpoints).

## Screen layout (owner's decisions, 2026-12-13)

- The whole phone is map: no top data strip, no bottom bar, system bars hidden (swipe from an edge for them).
- Controls have no backgrounds: white icons and text with a dark outline.
  - Top row, each button the size of NRST: MENU at the left; CENTER, N UP / TRK UP, DCLTR, MEASURE grouped close together at the right. Status text under MENU.
  - Bottom row, evenly spaced edge to edge: NRST, GS, DIS, ETE (ETA left out for now). Tap DIS/ETE to count to the destination or the next waypoint.
- The menu panel opens at half screen; swipe up for full, down for half or closed. It remembers half/full and the last tab.
- Airspace shading (bands and fills) is a Layers switch, off by default; outlines always show.
- Base maps: Chart (the web app's chart) or Garmin topo (elevation colors, no OSM). No terrain radar (red/yellow/green by altitude).
- Measure: the top-right MEASURE button; tap points on the map, each leg shows distance, true course and time at the current ground speed.
