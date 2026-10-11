# Squitter

An Android flight tracker for **unfiltered** ADS-B data: military, LADD/PIA-blocked and
anything else a community feeder picks up, with a fast, clean, dark-first app around it.

## Download

Every push builds a debug APK in GitHub Actions. Open the latest run of the **Build**
workflow under the repo's *Actions* tab and download the `app-debug` artifact (a zip
containing `app-debug.apk`), then sideload it.

## Data sources

The app talks to free community aggregators that expose the ADSBx v2 API shape
(`/v2/point/{lat}/{lon}/{radius}` etc.). Sources sit behind
[`AdsbSource`](app/src/main/java/app/squitter/data/source/AdsbSource.kt); the order in
[`AppContainer`](app/src/main/java/app/squitter/SquitterApp.kt) decides which one is
preferred and which are fallbacks.

| Source | Status | Limits / terms (checked Oct 2026) |
|---|---|---|
| [adsb.lol](https://api.adsb.lol/docs) | **Primary** | No key yet ("will require one in future, obtained by feeding"). Dynamic rate limits. Data is ODbL, so attribution is required. Asks production users to get in touch. Area queries are capped at 250 nm. |
| [adsb.fi](https://github.com/adsbfi/opendata) | Fallback | 1 request/second on public endpoints. Personal, **non-commercial** use only; must credit adsb.fi with a link. Area endpoint `v3/lat/{lat}/lon/{lon}/dist/{nm}` (the v2 one is deprecated), max 250 nm. |
| [Open Glider Network](https://www.glidernet.org) | Gliders & FLARM | Live APRS stream from aprs.glidernet.org:14580 (read-only login, range filter) plus the OGN Device Database. ODbL, attribution shown. Follows OGN's rules: devices with the no-tracking or stealth flag, or with `tracked=N` in the DDB, are never shown; devices not marked `identified=Y` are shown anonymously under a daily pseudonym; positions older than 10 minutes are dropped. |
| [hexdb.io](https://hexdb.io) | Airframe info | Manufacturer, model, registered owner. |
| [vrs-standing-data.adsb.lol](https://vrs-standing-data.adsb.lol) | Routes | Callsign → airports (Virtual Radar Server standing data). |
| [airplanes.live](https://airplanes.live/api-guide/) | Not used | Returned HTTP 403 with "please contact us… include a description of the project". Usable only after arranging access with them. |

Polling: the visible area (radius = centre to the farthest corner, plus 10%, capped at 250 nm)
is polled every 3 s while the app is in the foreground. Each source also has its own minimum
request interval (adsb.lol 2 s, adsb.fi 1.1 s). HTTP 429 backs off. Panning doesn't trigger
a request burst: a large camera move only ends the current 3 s wait early. Between polls,
aircraft are dead-reckoned from speed and track, and new reports are blended in over 1.5 s.

## Features

**Map**
- MapLibre with dark, light (OpenFreeMap) or satellite (Esri) base maps.
- Aviation chart overlays: FAA VFR sectional, VFR terminal, IFR area-low and IFR high (US, no
  key), and openAIP airspace (worldwide, needs a free key from openaip.net in Settings).
- Overlays: airports and runways (bundled OurAirports data), FIR boundaries (VATSpy data),
  US TFRs (FAA), RainViewer weather radar, and METAR dots coloured by flight category. Tap
  any of them for details.
- Aircraft are drawn as type-specific silhouettes (quad jet, widebody, narrowbody, bizjet,
  turboprop, light single/twin, helicopter, fighter, military transport, glider, balloon,
  drone, ground vehicle), coloured by altitude (legend included) or by category.
- Configurable labels (callsign, altitude, speed, type, minimum zoom).
- Trails for the selected aircraft or for everything. The selected aircraft also gets its
  full flight since takeoff from adsb.lol traces.
- Projected path ahead of the selected aircraft, plus its route line.
- Grouping when zoomed out, a 3D tilted mode with altitude sticks, range rings and a
  my-location dot.

**Gliders & FLARM (OGN)**
- Live OGN traffic is merged onto the map: gliders, tow planes, paragliders, hang gliders,
  balloons and light aircraft carrying FLARM, FANET or OGN trackers, including ones with
  no transponder. ADS-B wins when the same ICAO aircraft is on both feeds.
- Switch it on or off in Layers → Live feeds.
- The raw-data view shows the APRS beacon for identified devices.

**Filters & discovery**
- Filters: military, LADD/PIA, MLAT, interesting, altitude band, type, operator, squawk,
  airborne/ground.
- Presets: tankers, AWACS/ISR, VIP/government, police & medical helicopters, gliders &
  balloons.
- Discover screen:
  - "Notable now", which ranks emergencies, VIP flights, special-mission flights and rare
    types. No free API publishes real trending data.
  - Worldwide emergencies.
  - Preset lists, using the worldwide military feed where possible.
  - Rare-type hunt.
  - Types new to you.
  - Full LADD/PIA list.
- A worldwide military toggle that puts every /v2/mil aircraft on the map.
- A sortable list of everything in view; tap an aircraft to fly to it.

**Aircraft detail**
- Photo with credit, route (origin → destination with progress, checked against the
  aircraft's position) and status badges.
- Full stats plus airframe info: manufacturer, model, owner/operator and year built/age,
  from hexdb.io and adsb.fi.
- Altitude and speed charts.
- Signal info: RSSI, message count, NIC/NACp/SIL, ADS-B version.
- Links to ADS-B Exchange, adsb.lol, FlightAware, Planespotters and JetPhotos.
- Share as a link or as a rendered image card, view the raw JSON, or add the aircraft to
  your watchlist.

**Replay**
- Scrub the whole map back in time using adsb.lol's global history: 10-second snapshots in
  30-minute blocks, interpolated, at 1–120× speed. Each block is a ~20 MB download; the
  last two are cached.

**Alerts**
- A battery-aware foreground monitor, polling every 15 s to 5 min and 3× slower on battery
  saver or below 20%. It alerts on:
  - emergency squawks within a radius or anywhere
  - watchlist matches (hex, registration, callsign, type) anywhere or nearby
  - geofences around you or your home location
  - something passing overhead, optionally with a chime
  - aircraft holding or circling nearby
  - low flyers
- Notifications open the aircraft in the app.

**AR & sensors**
- AR camera view with labels over the aircraft in the sky. Tap a label to open it.
- A compass "what's that plane?" scope that turns with the phone.

**Platform**
- Home-screen widget: the nearest aircraft overhead and emergencies nearby.
- Quick Settings tile: tap to see what's above you; tap again to open that aircraft.
- Tablet/landscape layout with a side panel for details and the in-view list.
- `squitter://aircraft/<hex>` deep links.

**Settings**
- Units: ft/m, kt/km/h/mph, fpm/m/s, nm/km/mi.
- Home location, openAIP key, and data credits.

Regenerate the bundled airport data with `python3 tools/build_airports.py airports.csv runways.csv`
(CSVs from https://davidmegginson.github.io/ourairports-data/).

## Building

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

Kotlin, Jetpack Compose, MVVM, coroutines/Flow, Retrofit and kotlinx.serialization,
MapLibre Android. minSdk 26, target/compile SDK 37, AGP 9 with built-in Kotlin, JDK 21.
