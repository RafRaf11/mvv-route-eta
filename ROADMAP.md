# Roadmap and handover notes

Where the project stands, what's still open, and why some non-obvious things are the way they
are. Written so work can resume without the conversation history that produced it. Feature
history and architecture are in [`CHANGELOG.md`](CHANGELOG.md).

## Current state

All four phases of the "look and work like the mainstream transit apps" redesign are done:
dark mode, swappable from/to search, multiple departure options, and the full-screen map with a
draggable itinerary sheet and live location. Also in: timeline-style leg cards with expandable
intermediate stops, transfer rows, recent routes, countdown, share, calendar export, real line
geometry from OpenStreetMap, and Earlier/Later stepping on a saved route.

111 unit tests pass; CI (`.github/workflows/ci.yml`) runs them plus a debug build on every push.

## 1. Verify on a real device first

Most UI since the redesign was built against the compiler and tests only - no emulator was
available. Confirmed on-device so far: the expanded map and its sheet render. Still unconfirmed:

- [ ] Earlier / Later buttons step correctly, including across midnight
- [ ] The "Loading map and stops…" indicator appears and the map fills in afterwards
- [ ] U-Bahn / S-Bahn / tram lines follow their real OSM alignment (and fall back to straight
      lines when Overpass is unreachable, rather than showing nothing)
- [ ] Locate button: permission prompt, blue dot, recentre; message when no fix is available
- [ ] Share sheet and calendar hand-off
- [ ] Transfer rows, including a hand-built route that changes between two *different* stops
- [ ] Recent routes section after opening two or more routes
- [ ] Dark / light / system toggle, including status- and navigation-bar icon contrast

## 2. Open work, roughly by value

1. **Replace `fallbackToDestructiveMigration` with real Room migrations.** Any schema change
   today wipes every saved route *and* the downloaded timetable. Must happen before anyone else
   uses the app, and before the next feature that needs a new column.
2. **Persist resolved trip stop sequences.** Opening a route or stepping Earlier/Later re-scans
   the ~260MB `stop_times.txt` for that trip's stops (`GtfsImporter.readTripStopSequence`), so
   the map and stop list take seconds to appear each time. Caching results keyed by
   (tripId, board, alight) - in a file, or a Room table once migrations exist - would make
   repeat views instant. Invalidate on timetable refresh.
3. **Earlier/Later on the route planner's departure list.** The planner returns 5 options from
   *now* (`ConnectionScanRouter.findJourneys`); the reference apps let you page the timetable.
4. **Persist OSM alignments across sessions.** They're cached in memory only
   (`EstimationRepository.alignmentCache`), so each app start re-queries Overpass per line.
5. **Door-to-door walking legs** - from an address to the first stop. Everything is stop-to-stop.
6. **"Find an alternative onward connection"** from a mid-journey stop.
7. **Favourites / pinning**, distinct from the automatic recents.
8. **Release build hardening**: `isMinifyEnabled = false` in `app/build.gradle.kts`; enabling it
   needs keep rules for Room, kotlinx.serialization and osmdroid, verified on a device.
9. **Repository tests.** `EstimationRepository`, `GtfsSyncRepository` and
   `RoutePlanningRepository` are untested - they need Robolectric or an in-memory Room database.
10. **Deprecation cleanup**: `Icons.Filled.ArrowBack` (use AutoMirrored), `LocalLifecycleOwner`
    (moved to lifecycle-runtime-compose), `PreferenceManager`, `setBuiltInZoomControls`.

### Not buildable with the data available

Seen in the reference screenshots but sourced from parts of MVG's system this app can't reach:
ticket purchase, platform ("Gleis") numbers, and service-alert banners (replacement services,
construction notices). No UI work will produce these without a new data source.

## 3. Decisions worth knowing before changing things

- **Recents live in SharedPreferences, not Room** (`RecentRoutePreferences`). A Room column
  would bump the schema, and destructive migration would wipe the user's data. Same reasoning
  applies to any small new state until migrations exist.
- **Line geometry priority is OSM relation → OSRM (road modes only) → straight hops**
  (`EstimationRepository.alignmentFor`). OSRM only knows roads, so it must never be used for
  rail/tram - it would draw a confident, wrong line along the streets above a tunnel.
- **A relation that misses any of a leg's stops is rejected outright**
  (`RouteGeometry.worstStopDistanceMetres`). A line ref matches several relations (directions,
  branches); drawing the wrong branch is worse than a straight line.
- **Only real alignments are cached**, never the straight-line fallback, so a transient
  Overpass outage doesn't pin a degraded map for the rest of the session.
- **`RouteEstimationEngine.anchorFor()` exists for a reason**: `estimate()` adds the first
  leg's boarding buffer to whatever time it's given, so passing a departure directly returns the
  *next* connection. Any code that wants a specific departure must go through `anchorFor()`.
- **Stepping backwards needs `previousFirstDeparture()`**, because `estimate()` only scans
  forward. It checks every service day in the window: trips after midnight are encoded on the
  previous service day with hours ≥ 24.
- **Earlier/Later anchor on the scheduled departure, not the live one** - stepping from a
  delayed time would skip connections in between.
- **The estimate screen shows times before the map** (`EstimateViewModel.runEstimate`):
  `isLoading` covers only the estimate, `isLoadingDetails` the slow map/stop work. A new search
  cancels the previous job so a late result can't overwrite a newer one.
- **Transfer walking is an estimate**: straight-line distance at 1.1 m/s, rounded up
  (`LegTransfer`). The feed has no walking-route data. Note the planner only ever plans
  same-station changes, so walking distances only appear on hand-built routes.
- **Location is read only when the locate button is tapped**, via the platform
  `LocationManager` (no Play Services). Nothing is tracked in the background.
- **Icons are custom vector drawables** in `res/drawable`, because `material-icons-extended`
  isn't a dependency and core icon availability varies by version.

## 4. Building and checking

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Needs an Android SDK (platform 36, build-tools 35.0.0) via `local.properties` → `sdk.dir`, and
JDK 17+. The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`.
