<p align="center">
  <img src="docs/icon.svg" width="112" alt="MVV Route ETA icon: an amber clock above a teal route line">
</p>

<h1 align="center">MVV Route ETA</h1>

<p align="center">
  <b>Door-to-door arrival times for the Munich routes you already ride.</b><br>
  An Android app for the MVV network, with live delays.
</p>

<p align="center">
  <a href="https://github.com/RafRaf11/mvv-route-eta/actions/workflows/ci.yml"><img src="https://github.com/RafRaf11/mvv-route-eta/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="License: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin and Jetpack Compose">
</p>

An Android app (Kotlin, Jetpack Compose) that gives a reliable arrival time for a route **you
already know** through Munich's MVV network, instead of recomputing its own route each time.
Define a route once as a list of legs (board stop → line → alight stop, optionally from and to a
street address) and get a door-to-door estimate with live delays. A leg can name more than one
line where two of them run the same stretch, and the estimate then takes whichever leaves first.

A saved route can be turned round into the way back in one tap, and "Arrive by" finds the latest
connection that still gets you there by a given time. The app also quietly records how late each
departure really was - on the phone, from live data it had already fetched - and shows the
resulting punctuality per route and per leg.

<p align="center">
  <img src="docs/screenshots/route-live.png" width="260" alt="A saved route with live delay data: the next departure, the U4 leg and the change at Odeonsplatz">
  <img src="docs/screenshots/new-route.png" width="260" alt="Creating a new route: picking a start and end stop">
  <img src="docs/screenshots/fastest-route.png" width="260" alt="The fastest connections found for the new route">
</p>

<p align="center">
  <img src="docs/screenshots/tablet-fastest-route.png" width="540" alt="The new route on a tablet held sideways">
  <img src="docs/screenshots/tall-route-live.png" width="250" alt="The saved route with its map on a tablet held upright">
</p>

<p align="center"><sub>Phone and tablet, with example routes between public stops. Map © OpenStreetMap contributors.</sub></p>

## Features

- **Your route, not the planner's**: legs of board stop → line → alight stop, optionally from and
  to a street address, with several lines allowed per leg.
- **Live door-to-door estimate** with delays, walking times and the connection actually taken.
- **Way back in one tap** and **Arrive by** for the latest connection that still makes it.
- **Punctuality history** per route and per leg, recorded on the phone.
- **Two home-screen widgets** showing the next departures and the total travel time.
- **Departure alerts**, one-off or repeating, and a live notification for the trip you're on.
- **Itinerary map**, alternative onward connections, saved places, favourites.
- **Backup** export/import and an English/German UI.

## Data sources

Everything runs on the device; there is no backend.

- **MVV GTFS timetable**: official open data, downloaded and indexed on the phone.
- **MVG live departures and route planner**: an **unofficial**, undocumented API
  (`www.mvg.de/api/bgw-pt/v3`). It can change or be restricted at any time; the app falls back to
  timetable-only estimates when it fails, and Settings has a switch to turn live data off.
- **OpenStreetMap** tiles (osmdroid), **Overpass** and **OSRM**: community services for the map
  and line geometry, with no uptime guarantee; failures fall back to simpler drawings.

This is a personal, non-commercial project and isn't affiliated with MVV or MVG.

## Building

Needs JDK 17+ and an Android SDK with platform 37 and build-tools 36.0.0. Point
`local.properties` at the SDK (`sdk.dir=/path/to/android-sdk`) or set `ANDROID_HOME`.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`; sideload it with "install unknown apps"
allowed.

The version code is the git commit count, so a build from a newer commit always installs as an
update. Build from a full clone, not a shallow one.

### Signing

- **Debug**: signed with the key committed in `app/keystore/debug.keystore`, so APKs built on any
  machine install as updates over each other and keep saved routes. Debug keys aren't secret.
- **Release** (`./gradlew :app:assembleRelease`, minified with R8): uses a real key if
  `keystore.properties` exists in the project root (never committed), otherwise the debug key, so
  it installs over the debug build:

  ```properties
  storeFile=path/to/release.jks
  storePassword=...
  keyAlias=...
  keyPassword=...
  ```

## Tests and CI

- `./gradlew :app:testDebugUnitTest`: unit tests, including Room and Compose UI tests on the JVM
  through Robolectric.
- `./gradlew :app:connectedDebugAndroidTest`: the Room migration test, which needs a device or an
  emulator.
- `./gradlew :app:lintDebug`: Android Lint.

GitHub Actions (`.github/workflows/ci.yml`) validates the Gradle wrapper and runs the unit tests,
lint, and the debug and release builds on every push and pull request. A second job runs the
migration test on an emulator. Dependabot keeps `gradle/libs.versions.toml` and the workflow's
actions up to date.

## More documentation

- [`CHANGELOG.md`](CHANGELOG.md): architecture, feature history and known limitations.
- [`ROADMAP.md`](ROADMAP.md): current state, what still needs checking on a device, and the
  reasoning behind non-obvious decisions. Read it before changing the database, map geometry or
  the estimate loading flow.
- [`CLAUDE.md`](CLAUDE.md): how changes get made, tested and merged when working with Claude Code.

## License

[GPL-3.0](LICENSE). You may use, change and share the code; versions you distribute must be
GPL-3.0 as well.
