# MVV Route ETA

An Android app (Kotlin, Jetpack Compose) that gives a reliable arrival time for a route **you
already know** through Munich's MVV network, instead of recomputing its own route each time.
Define a route once as a list of legs (board stop → line → alight stop, optionally from and to a
street address) and get a door-to-door estimate with live delays. A leg can name more than one
line where two of them run the same stretch, and the estimate then takes whichever leaves first.

A saved route can be turned round into the way back in one tap, and "Arrive by" finds the latest
connection that still gets you there by a given time. The app also quietly records how late each
departure really was - on the phone, from live data it had already fetched - and shows the
resulting punctuality per route and per leg.

Features include favourites, departure alerts (one-off and repeating), two home-screen widgets,
an itinerary map, alternative onward connections, saved places, backup export/import and an
English/German UI.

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
