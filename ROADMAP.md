# Roadmap and handover notes

Where the project stands, what's still open, and why some non-obvious things are the way they
are. Written so work can resume without the conversation history that produced it. Feature
history and architecture are in [`CHANGELOG.md`](CHANGELOG.md).

## Current state

The redesign (dark mode, swappable from/to search, multiple departure options, full-screen map
with a draggable itinerary sheet and live location) is done, and a round of on-device feedback
has been worked through:

- **Speed**: `stop_times.txt` is indexed by trip (`StopTimesIndex`), so saving a route and loading
  a leg's stops read a few kilobytes instead of ~260MB. The estimate screen shows timetable times
  and stops first, then live delays; every leg's live departures are fetched in parallel.
- **"S-Bahn" line** (`ANY_SBAHN`): any S line between two stations, for the Stammstrecke.
- **Map**: real line paths and walking paths from MVG's route planner, stop dots snapped onto the
  lines, station names only when zoomed in, standard OSM tiles.
- **Look**: blue/slate palette sampled from the official app; new launcher icon.
- **Data safety**: Room migrations replace the destructive fallback (see below).

Confirmed on a device: real U-Bahn/S-Bahn/bus paths, walking paths, snapped stops, the map style,
no freeze when expanding stops. 118 unit tests pass; CI (`.github/workflows/ci.yml`) runs them
plus a debug build on every push.

## 1. Still to verify on a device

- [ ] Earlier / Later buttons step correctly, including across midnight
- [ ] A saved "S-Bahn" route shows different S lines and their live delays
- [ ] Locate button: permission prompt, blue dot, recentre; message when no fix is available
- [ ] Share sheet and calendar hand-off
- [ ] Dark / light / system toggle, including status- and navigation-bar icon contrast
- [ ] `./gradlew :app:connectedDebugAndroidTest` (the migration test) on a phone or emulator

## 2. Open work, roughly by value

1. **Departure alerts** for a pinned route ("leave now: U6 in 5 min, +2").
2. **Home-screen widget** with the favourite route's next departure and ETA.
3. **Favourites / pinning**, distinct from the automatic recents - now possible as a Room column
   with a migration.
4. **Cancellations and disruptions**: MVG departures carry `cancelled`/`sev`; flag a cancelled leg
   and move to the next connection.
5. **Earlier/Later on the route planner's departure list** (`ConnectionScanRouter.findJourneys`
   returns 5 options from *now* only).
6. **Platform numbers** - MVG route parts include a platform per stop.
7. **Door-to-door walking legs** from an address or the current location.
8. **"Find an alternative onward connection"** from a mid-journey stop.
9. **Release build hardening**: `isMinifyEnabled = false`; enabling it needs keep rules for Room,
    kotlinx.serialization and osmdroid, verified on a device. Also a stable release signing key.
10. **Repository tests**: `EstimationRepository` (MVG path/walk matching especially - the API is
    unofficial), `GtfsSyncRepository`, `RoutePlanningRepository`.
11. **Deprecation cleanup**: `Icons.Filled.ArrowBack` (use AutoMirrored), `LocalLifecycleOwner`
    (moved to lifecycle-runtime-compose), `PreferenceManager`, `setBuiltInZoomControls`.

### Not buildable with the data available

Ticket purchase and service-alert banners need parts of MVG's system this app can't reach.

## 3. Decisions worth knowing before changing things

### Database
- **Every schema change needs a migration.** Bump `AppDatabase.SCHEMA_VERSION`, build once so
  Room exports `app/schemas/.../<n>.json` (commit it), and add a `Migration(n-1, n)` to
  `ALL_MIGRATIONS` in `Migrations.kt` (the file has a worked example). `MigrationsTest` fails the
  build until the migration exists; the instrumented `MigrationTest` checks the result against
  Room's expected schema. Only versions below `FIRST_MIGRATED_VERSION` (4, pre-release
  development) and downgrades are still wiped.
- **Recents live in SharedPreferences** (`RecentRoutePreferences`) - chosen before migrations
  existed. Fine to leave; new state can now go in Room.

### Timetable files
- **`StopTimesIndex`** stores each trip's byte ranges in `stop_times.txt` as `stop_times.idx`,
  keyed on the file's size and modification time, so a new timetable download rebuilds it. It's
  built in the background at app start (`GtfsSyncRepository.warmUp`); any lookup before that
  waits for it. If it can't be built, lookups fall back to a full streaming pass.

### Live data
- **Live delays come from two sources** (`EstimationRepository.estimateWithLive`): a timetable
  pass first finds each leg's likely departure, then every leg's sources are requested at once,
  aimed at that leg's own time. (1) The stop's departure board, with `offsetInMinutes` bucketed
  to 10 minutes - MVG returns only ~30 departures, so a single "from now" request missed later
  legs. Matched on line and planned time within 2 minutes; the destination only breaks ties,
  since GTFS and MVG name places differently. (2) If that has no live value, MVG's journey
  planner for the same departure. Requests are cached 30s and time out after ~7s.
- **The estimate screen loads in stages** (`EstimateViewModel.runEstimate`): timetable estimate
  -> stops and a quick map -> live estimate and real geometry in parallel. If the live run picks
  different trips, stops are reloaded. A new search cancels the previous job.
- **Live detail per leg comes from MVG's journey planner** (`liveLegDetails`): the same
  `routes` request the map uses (shared through a 30s cache) finds the part leaving at the exact
  scheduled minute and gives the real line label and a live delay per intermediate stop.
  `EstimateViewModel.displayResult` swaps an "S-Bahn" leg's label for the running line (live,
  else the timetable's `linePerLeg`); lookups keep using `result`, whose legs are the saved ones.
  The arrival at the alight stop still uses the boarding delay.
- **"S-Bahn" (`ANY_SBAHN`)** matches every numbered S line (`isNumberedSBahn`, so not "SEV S5"
  buses) in the importer, the live match and the map. The editor offers it where two or more S
  lines call; the planner converts an S leg when board and alight share two or more S lines.

### Map geometry
- **Line path priority: MVG route planner -> OSM relation via Overpass -> OSRM (road modes only)
  -> straight hops** (`EstimationRepository.alignmentFor`). MVG's `routes` endpoint returns each
  part's real path as an encoded polyline; it's on the same servers as live data, so it works
  wherever delays do. The public Overpass servers were unreachable or overloaded in testing,
  which is why rail lines used to stay straight.
- **OSRM must never be used for rail/tram** - it would draw a confident, wrong line along the
  streets above a tunnel.
- **Walking paths** (`walkBetween`) come from an MVG journey riding both legs (the part's
  `interchangePathPolyline`), else a walking-only MVG journey between two different stations,
  else a straight dotted hop. Under 25m isn't drawn.
- **Real paths and walks are cached on disk** in `files/gtfs/alignments/`, never the straight
  fallback, so a transient outage doesn't pin a degraded map.
- **Stop dots are snapped onto the drawn line** (`RouteGeometry.snapToPath`, 350m limit):
  GTFS station coordinates are the centre of the whole station.
- **Map tiles are plain OSM**, unfiltered. CARTO's basemaps now require an API key, and colour
  filters on OSM tiles looked wrong.

### Estimates
- **`RouteEstimationEngine.anchorFor()` exists for a reason**: `estimate()` adds the first
  leg's boarding buffer to whatever time it's given, so passing a departure directly returns the
  *next* connection. Any code that wants a specific departure must go through `anchorFor()`.
- **Stepping backwards needs `previousFirstDeparture()`**, because `estimate()` only scans
  forward. It checks every service day in the window: trips after midnight are encoded on the
  previous service day with hours >= 24.
- **Earlier/Later anchor on the scheduled departure, not the live one** - stepping from a
  delayed time would skip connections in between.
- **Transfer walking time is an estimate**: straight-line distance at 1.1 m/s, rounded up
  (`LegTransfer`). The drawn walking path doesn't feed into it yet.

### Other
- **Location is read only when the locate button is tapped**, via the platform
  `LocationManager` (no Play Services). Nothing is tracked in the background.
- **Icons are custom vector drawables** in `res/drawable`, because `material-icons-extended`
  isn't a dependency. The launcher icon's "MVV" is drawn as strokes (vector drawables can't use
  fonts) and has a monochrome layer for themed icons.

## 4. Building and checking

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

```bash
./gradlew :app:connectedDebugAndroidTest
```

The second needs a connected phone or emulator. Both need an Android SDK (platform 36,
build-tools 35.0.0) via `local.properties` -> `sdk.dir`, and JDK 17+. The debug APK lands in
`app/build/outputs/apk/debug/app-debug.apk`.
