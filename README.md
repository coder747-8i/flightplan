# Flightplan

A flight planner for the US, available as a native desktop app and as a self-hostable web app.
Both have the same features.

**For planning only.** Flightplan is not a substitute for an official briefing, current charts,
NOTAMs or the aircraft's POH.

## Features

- **Vector sectional chart** with switchable layers and a Garmin-style altitude filter.
  Country borders and state borders are separate toggles, and a Taxiways & aprons layer
  appears when you zoom in on an airport (taxiways come from the OpenStreetMap data in the
  OpenFreeMap basemap).
- **Route planning**: vertical profile (terrain, obstacles, airspace), navlog with winds aloft
  and fuel stops, weight & balance, NOTAMs, FBO and airport info, and a ruler.
- **Weather**: radar and forecast radar on a five-day timeline, METAR, TAF, PIREP,
  AIRMET/SIGMET, G-AIRMET and TFRs (plus Windy in the web app).
- **Go / no-go** call against your personal minimums.
- **Export**: FltPlan Go, FltPlan.com, Garmin `.fpl`, GPX, KML, and a printable briefing.
- **Aircraft**: step-by-step creation, duplicate, import and export.

### Planning ahead

- **Five-day timeline.** The timeline under the chart sets the departure time, and the weather
  follows it. Each product is shown as published by its source: live NEXRAD now, then HRRR
  forecast radar (about 36 to 48 hours out), then the WPC National Forecast Chart (days 1 to 3)
  and the WPC precipitation forecast (days 4 and 5). An SPC convective outlook layer covers
  days 1 to 8. Winds aloft, the navlog and the airport forecasts follow the timeline too.
  Press play to animate.
- **Go / no-go.** With a route loaded, the Route panel gives a green, yellow or red call for
  the departure time. It checks departure and arrival weather against the personal minimums
  set in Settings: ceiling, visibility, wind, gusts, crosswind on the best runway, thunder and
  density altitude. Weather comes from the METAR, then the TAF, then NWS NBM guidance. Along
  the route it reads the WPC forecast chart and SPC convective outlook for the day of the
  flight, and checks G-AIRMETs, SIGMETs, strong winds aloft over mountains, terrain clearance,
  TFRs, prohibited and restricted areas, fuel, weight & balance and night. The timeline is
  coloured with the call for departures every 3 hours, so green stretches are good windows.
  The call is advice only: the pilot in command decides.
- **Fuel stops.** Hover an airport in the middle of the route and tap the pump (or use the
  airport card) to land there and top off. Each leg between stops gets its own climb, descent
  and fuel check, with a configurable ground time (45 minutes by default), and the stop's
  weather is checked for the time of arrival.
- **Ruler.** The Measure button (or R) gives distance in NM, statute miles and km, with true
  and magnetic course and time at the cruise speed. Ends snap to airports and navaids.
- **Winds aloft** come from the NWS winds-aloft forecast (FB) of the nearest station, about 24
  hours ahead. Beyond that the navlog plans with no wind and says so.
- **Briefing** page and PDF lead with the call, then the navlog, weather and chart.

### Export and aircraft files

Nothing is filed with the FAA.

- **FltPlan Go**: scan the route's QR code with an iPad or iPhone and paste the route into a
  new FltPlan Go plan. Airports with a three-character FAA id get FltPlan's K prefix
  (C80 becomes KC80) and lat/long points go in as coordinates (3430N/11230W). See
  [docs/fltplan-go.md](docs/fltplan-go.md).
- **FltPlan.com**: form fields ready to copy. Save the plan rather than filing it, and it
  syncs to FltPlan Go.
- **Files**: Garmin `.fpl` (Garmin avionics, Garmin Pilot, ForeFlight), GPX and KML. The icon
  next to the share icon opens `.fpl` and `.gpx` files.
- **Aircraft** files are `.fpaircraft.json`; the format is in
  [docs/aircraft-format.md](docs/aircraft-format.md). The web app saves aircraft on the server,
  so they are shared by every device that opens it.

## Install and run

### Desktop app (Windows, macOS, Linux)

`native/` is a native desktop app written in Rust with [egui](https://github.com/emilk/egui):
no browser, no webview. It links the server crate as a library, so the airport database,
terrain and weather code is shared with the web app.

```bash
cd native
cargo run --release              # run
cargo build --release            # binary at native/target/release/flightplan
```

On first launch a setup screen walks through the app, installs the chart data, offers the
optional FAA NOTAM key and sets up an aircraft. Help (bottom left) brings it back, along with a
tour of the screen. Data lives in the per-user data folder
(`~/.local/share/flightplan`, `~/Library/Application Support/io.github.coder747-8i.Flightplan`,
`%APPDATA%\coder747-8i\Flightplan\data`); `FP_DATA_DIR` overrides it.

### Web app

Requires Rust and Node.

```bash
./run.sh          # builds web + server, serves http://0.0.0.0:8787 (PORT and FP_BIND change it)
```

For development, run `npm --prefix web run dev` (port 5173, proxies `/api` and `/tiles` to
8787). Without built data the server starts in setup mode and the app opens its setup screen.

### Self-hosted server (Proxmox LXC)

A self-hosted server serves the web app, builds the FAA chart data itself and hands that data,
saved plans and aircraft to connected desktop apps. The server is compiled on your own computer
into one package (Docker needed), copied to a Proxmox host, and installed into a bare,
unprivileged Debian 12 container that runs only Flightplan, on port **1826** of its LAN address.
Nothing is compiled on the server and nothing is downloaded from GitHub.

```bash
deploy/build-package.sh                                   # -> dist/flightplan-server-linux-x86_64.tar.gz
scp dist/flightplan-server-linux-x86_64.tar.gz root@<proxmox-host>:
ssh root@<proxmox-host>
tar xzf flightplan-server-linux-x86_64.tar.gz
TUNNEL_IP=<cloudflared-machine-ip> bash flightplan/deploy/flightplan-lxc.sh
```

`TUNNEL_IP` is only needed with a Cloudflare tunnel (see below). The script prints the address
and the setup code; open the address and follow the walkthrough. The container:

- contains only what Flightplan needs (no compilers, mail, cron, rsyslog, man pages or SSH; use
  `pct enter <id>`) and runs the server as an unprivileged `flightplan` user under a
  locked-down systemd unit;
- builds the FAA chart data itself: every 6 hours it checks the FAA's current 28-day cycle and,
  when it has changed, downloads, builds and installs the new data, restarts, and deletes the
  build files (`journalctl -u flightplan-data`; `FORCE=1 flightplan-data-update` rebuilds now).
  The first build starts right after installing and takes 10 to 30 minutes; the web app's setup
  screen shows its progress;
- serves that data to every connected desktop app (see [Desktop app sync](#desktop-app-sync)).

**Updating**: build a new package, copy and unpack it on the Proxmox host as above, then run
`CTID=<id> UPDATE=1 bash flightplan/deploy/flightplan-lxc.sh`. This keeps all data, passwords and
settings, and applies Debian updates. Without Proxmox, copy the package to any Debian 12 machine
and run `TARBALL=<package> bash flightplan/deploy/install.sh` as root (it also updates).

**Sizing** (measured on a full build): 1 GB RAM plus 512 MB swap is enough (the server idles at
about 11 MB and stays under about 200 MB; the data build peaks under about 800 MB), and 8 GB of
disk (Debian about 0.5 GB, Flightplan about 0.4 GB, chart data about 0.45 GB, about 1.3 GB of
temporary files during a build, plus a terrain cache that grows with the routes planned).
Settings, as environment variables: `CTID`, `CT_HOSTNAME`, `CORES`, `RAM`, `SWAP`, `DISK`,
`STORAGE`, `BRIDGE`, `IP`/`GW`, `VLAN`, `PORT`, `TUNNEL_IP` (documented at the top of the
script).

**Cloudflare tunnel**: run `cloudflared` on any machine on the same network and point a public
hostname at `http://<container-ip>:1826`. Pass `TUNNEL_IP=<that machine's IP>` to the installer
so the container trusts the tunnel's forwarded headers (visitor address, HTTPS) from that
machine only. Without it, forwarded headers are trusted from anyone on the LAN.

## Chart data pack

The desktop app's setup screen and **Settings → Chart data** install a data pack
(`flightplan-data.zip`, about 180 MB) in one of three ways: download it, import the zip, or copy
it from a folder (an unzipped pack, or a checkout with `data/build` and `tiles`). The new data
is checked before it replaces the old and takes effect without a restart. A desktop app
connected to a Flightplan server gets its data from the server instead.

Data expires with the FAA's 28-day cycle, and the app says when the installed data is out of
date.

## Building the data

### Data pack script

`pipeline/build_datapack.sh` downloads the current FAA cycle, runs the whole pipeline and writes
`dist/flightplan-data.zip` (about 10 to 20 minutes). Add `--install` to put it straight into the
desktop app (close the app first), or import the zip from the app. Run it again each cycle. It
needs Python 3, git, make, a C++ compiler and the SQLite and zlib headers to build tippecanoe
the first time; the top of the script lists the packages per OS (on Windows, use WSL). `--help`
shows the options.

### GitHub workflow

`.github/workflows/data.yml` can be run manually to build the pack and publish it on the `data`
release, which is the app's default download address. Release downloads need the repository to
be public; for a private fork, set the `FP_DATA_URL` repository variable to a public address
before building the installers.

### Step by step

Needs Python 3, Rust and Node. [tippecanoe](https://github.com/felt/tippecanoe) must be on your
PATH or in `~/.local/bin`.

```bash
python3 -m venv .venv && .venv/bin/pip install "duckdb<2" shapely
python3 -I pipeline/fetch_faa.py          # current NASR cycle + Digital Obstacle File
python3 -I pipeline/fetch_arcgis.py
python3 -I pipeline/build_nasr.py
.venv/bin/python -I pipeline/build_airspace.py
.venv/bin/python -I pipeline/build_airspace_index.py
python3 -I pipeline/build_airways.py
.venv/bin/python -I pipeline/fetch_overture_fbo.py
.venv/bin/python -I pipeline/build_fbo.py
./pipeline/build_tiles.sh
```

## Sign-in

The web app is locked with a password. On first start the server prints a one-time **setup
code** (also in `data/setup-code.txt`). Open the app and follow the short walkthrough: a name
(used in the greeting), single-user or multi-user, the setup code, a password (10 or more
characters) and an optional sign-in picture. It then offers to connect the desktop app.

- **Single user** (the default): the sign-in screen greets the user by name and asks only for
  the password.
- **Multiple users**: everyone signs in with their name and password and has their own plans,
  aircraft and minimums. The owner (the first account) adds and removes people.

A sign-in lasts 30 days of use (90 at most). **Settings → Sign-in** covers the name, password,
who uses the app and the list of people (owner), the sign-in picture (owner), connected desktop
apps, and signing out (here or everywhere).

**Forgotten password**: on the server, from `server/` with `FP_ROOT=..`, run
`./target/release/flightplan-server set-password` (the owner) or
`./target/release/flightplan-server set-password "Sam"` (another person). It sets a new password
and signs that person out everywhere.

### Desktop app sync

Saved plans (routes) and aircraft sync between the desktop app and the web app, in both
directions and instantly. In the web app, **Settings → Sign-in → Connect a desktop app** shows
the server's address and a pairing code (single use, valid for 10 minutes). In the desktop app,
enter both under **Settings → Sync with a Flightplan server**, or on the Chart data step of the
first-run screen (**From my Flightplan server**), and press Connect. The desktop app then gets
its chart data from the server, and new FAA cycles arrive automatically.

On first connecting, both sides' aircraft are combined; after that the newest save wins. The
desktop app keeps a device token (not the password) in `sync.json` in its data folder. It can
be disconnected from either side, and changing the password or "sign out everywhere"
disconnects it too.

### Running on the internet

The server is meant to sit behind an HTTPS reverse proxy. With [Caddy](https://caddyserver.com):

```
flightplan.example.com {
    reverse_proxy 127.0.0.1:8787
}
```

Run the server with:

```bash
FP_BIND=127.0.0.1 FP_TRUST_PROXY=1 ./run.sh
```

- `FP_BIND=127.0.0.1` listens only on the local machine, so the proxy cannot be bypassed.
- `FP_TRUST_PROXY=1` takes the visitor's address and HTTPS from the proxy's `X-Forwarded-For`
  and `X-Forwarded-Proto` headers (per-visitor rate limits, `Secure` cookies, HSTS). Only set it
  behind a proxy you control.
- `FP_SECURE_COOKIES=1` marks cookies `Secure` even when the server cannot see HTTPS.

Security measures: Argon2id password hashing (at most two checks at a time), a one-time setup
code for the first password, single-use pairing codes and hashed device tokens for desktop apps,
identical response and timing for a wrong name and a wrong password, back-off after 5 wrong
tries per address (30 s, doubling up to an hour) plus a slow-down for everyone while many tries
fail, `HttpOnly` / `SameSite=Strict` session cookies stored only as hashes, a custom-header
check on every change (no cross-site requests), a Content-Security-Policy,
`X-Frame-Options: DENY`, `nosniff` and a strict referrer policy. Every API call and chart tile
needs a session; only the page, the sign-in screen and its picture are public. Keep the machine
and Flightplan up to date.

## Configuration

Optional keys (the FAA NOTAM API, and a Windy map key for the web app) are added in the app under
**Settings** or during setup. They are stored in `data/settings.json` (desktop app:
`settings.json` in its data folder), which is git-ignored. Alternatively, copy `.env.example` to
`.env`. Never commit either file.

| Variable | Purpose |
| --- | --- |
| `PORT` | Server port (default 8787) |
| `FP_BIND` | Address to listen on (default `0.0.0.0`) |
| `FP_ROOT` | Project root for the server binary (default `..`) |
| `FP_TRUST_PROXY` | Trust `X-Forwarded-*` headers from a reverse proxy |
| `FP_SECURE_COOKIES` | Always mark cookies `Secure` |
| `FP_DATA_DIR` | Desktop app data folder |
| `FP_DATA_URL` | Build-time default download address of the data pack |

## Project layout

- `web/`: Svelte 5 + MapLibre GL, served as static files
- `server/`: Rust (axum), a library plus the `flightplan-server` binary: airport data, search,
  terrain profiles, the weather/NOTAM proxy, data-pack setup and static hosting
- `native/`: the desktop app (Rust + egui), linking the server crate
- `pipeline/`: Python scripts that build the chart tiles (PMTiles) and `aviation.sqlite` from
  FAA data
- `deploy/`: package builder and Proxmox LXC installer

## Data sources and credits

- FAA NASR 28-day subscription, FAA AIS open data (airspace), FAA Digital Obstacle File
- aviationweather.gov: METAR, TAF, PIREP, AIRMET/SIGMET, G-AIRMET, and the NWS winds-aloft
  forecast (FB) for the navlog and the winds layer; FAA TFR feed
- Iowa Environmental Mesonet: NEXRAD radar, HRRR forecast reflectivity, NBM text guidance
- NOAA map services (mapservices.weather.noaa.gov): WPC National Forecast Chart and
  precipitation forecasts, SPC convective outlooks
- Terrain from Mapzen/AWS Terrarium; basemap from OpenFreeMap (OpenStreetMap)
- FBOs from Overture Maps places plus FAA airport remarks
- Optional: the FAA NOTAM API, and a Windy map key for the web app

## License

Flightplan is free software under the [GNU Affero General Public License v3.0 only](LICENSE).
If you run a modified version as a network service, you must offer its users the source of
that version. Bundled third-party assets keep their own licenses (the Inter font is under the
SIL Open Font License, see `native/assets/fonts/Inter-LICENSE.txt`), and the chart data comes
from the FAA and Overture Maps under their terms.

## Disclaimer

Flightplan is for planning only. It is not a substitute for an official briefing, current
charts, NOTAMs or the aircraft's POH. The go / no-go call is advice; the pilot in command
decides.
