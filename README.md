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
| [airplanes.live](https://airplanes.live/api-guide/) | Not used | Returned HTTP 403 with "please contact us… include a description of the project". Usable only after arranging access with them. |

Polling: the visible area (radius = centre to the farthest corner, plus 10%, capped at 250 nm)
is polled every 3 s while the app is in the foreground. Each source also has its own minimum
request interval (adsb.lol 2 s, adsb.fi 1.1 s). HTTP 429 backs off. Panning doesn't trigger
a request burst: a large camera move only ends the current 3 s wait early. Between polls,
aircraft are dead-reckoned from speed and track, and new reports are blended in over 1.5 s.

## Features (MVP)

- Full-screen MapLibre map with OpenFreeMap's dark style (no API key). Aircraft are drawn as
  silhouettes (jet, heavy, light, helicopter, ground vehicle) rotated to their track. They
  move smoothly between polls.
- Tap an aircraft to open the detail sheet with callsign, registration, type, altitude,
  ground speed, vertical rate, squawk, hex, source (ADS-B/MLAT/TIS-B/ADS-R) and flags
  (military, LADD, PIA, interesting). Drag the sheet up for more, or down to close it.
- Aircraft photos from the [Planespotters.net photo API](https://www.planespotters.net/photo/api)
  (the same source ADS-B Exchange uses), looked up by hex with registration as fallback. Per
  their terms, the photographer is credited on the image, tapping it opens the photo page,
  and requests send a User-Agent with a contact URL. A photo is fetched only when you open
  an aircraft, and results are cached for the session.
- Search by callsign, registration or hex. Aircraft already on the map show up instantly,
  plus API lookups for anything worldwide.
- Follow mode keeps the selected aircraft centred. Panning stops it; pinch-zoom doesn't.
- Emergency squawks (7500/7600/7700 and readsb emergency states) get a red icon, a pulsing
  halo and a tappable alert strip at the top.

## Building

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

Kotlin, Jetpack Compose, MVVM, coroutines/Flow, Retrofit and kotlinx.serialization,
MapLibre Android. minSdk 26, target/compile SDK 37, AGP 9 with built-in Kotlin, JDK 21.
