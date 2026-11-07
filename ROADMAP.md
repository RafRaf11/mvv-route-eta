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
- **Favourites, departure alerts and a home-screen widget** (not yet confirmed on a device).
- **Two widgets** (not yet confirmed on a device): a route widget that asks which route to
  show, and a favourites widget listing every pinned route.
- **Overnight batch** (confirmed on a device): cancelled trains skipped with a note,
  MVG disruption notes as amber chips, platform numbers, live arrival delay at the final stop,
  Earlier/Later in the route planner, walk from your location to the first stop, alternative
  onward connections from each change, MVG matching tests, minified release build, a pinned
  debug signing key, and no compiler warnings.

- **Start and finish addresses** (confirmed on a device, apart from alerts and the widget with
  an address): door-to-door estimates from a street address to a street address, see
  "Addresses" below.

Confirmed on a device: real U-Bahn/S-Bahn/bus paths, walking paths, snapped stops, the map style,
no freeze when expanding stops, and the overnight batch. 158 unit tests pass; CI (`.github/workflows/ci.yml`) runs them
plus a debug build on every push.

## 1. Still to verify on a device

- [ ] Earlier / Later buttons step correctly, including across midnight
- [ ] A saved "S-Bahn" route shows different S lines and their live delays
- [ ] Locate button: permission prompt, blue dot, recentre; message when no fix is available
- [ ] Share sheet and calendar hand-off
- [ ] Dark / light / system toggle, including status- and navigation-bar icon contrast
- [ ] Pinning: star in the list and on the estimate screen; pinned routes sort first
- [ ] Departure alert: permission prompt, notification on time, moves later when delayed,
      "connection changed" when a later leg is a different trip, survives a reboot
- [ ] Widget: shows the first pinned route, refresh button, rolls on after departure,
      tap opens the route
- [ ] Route widget: placing one asks for the route; two widgets show two different routes and
      each opens its own; long-press > widget settings changes it; an old widget keeps showing
      the first favourite
- [ ] Favourites widget: lists every pinned route, scrolls when there are more than fit, rows
      open their route, pinning/unpinning updates it
- [x] A cancelled train is skipped and named; amber notes appear on disrupted legs
- [x] Platform numbers under board/alight stops; a changed platform shows in red
- [x] Earlier/Later under the route planner's options
- [x] "From here": location prompt, walking time, "leave by", walk drawn on the map
- [x] "Find alternative onward connection" under each change
- [x] Addresses: start/finish fields find "Musterstraße 12" and "Beispielweg 4";
      saving measures the walks; existing routes survive the schema 5 -> 6 upgrade
- [x] "Find fastest route" from an address to an address fills in the legs and both addresses;
      every planned line name matches the timetable (no "line name wasn't found" on save)
- [x] Estimate: "Leave ... by", "At ..." and door-to-door time in the summary
- [x] Map: both address walks and markers, each walk touching the end of its line
- [x] Estimate: walk rows above the first and below the last leg
- [ ] Alert with a start address fires N min before *leaving home*; widget shows "Leave HH:mm"
- [ ] `./gradlew :app:connectedDebugAndroidTest` (the migration test) on a phone or emulator

## 2. Open work, roughly by value

Everything from the previous list is done (see CHANGELOG entry 16). Ideas for next:

1. **Countdown and live data in the widget between refreshes** - e.g. a `Chronometer`
   counting down to departure, which RemoteViews supports without app wake-ups.
2. **Recurring commute alerts** ("every weekday, 10 min before the first train after 07:30")
   instead of one-off alerts for a chosen connection.
3. **Use a picked alternative** from "Find alternative onward connection" as the plan for this
   trip (today the sheet is informational).
4. **Walking leg into the estimate**: done for saved start addresses (see "Addresses"); the
   ad-hoc walk from your GPS position still only shows "leave by".
5. **Repository tests with an in-memory Room database** (Robolectric) for `EstimationRepository`
   end to end.
6. **A real release key** in `keystore.properties`, then switch the phone to the release build
   (4.3 MB instead of 35 MB). Switching keys needs one uninstall, so export routes first - which
   would need a small export/import feature.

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

### Favourites, alerts, widget
- **Pinned is a Room column** (`preferred_routes.pinned`, schema 5, `MIGRATION_4_5`). Pinned
  routes sort first; a route widget set to "First favourite" shows the first pinned one.
- **Alerts** (`alerts/`): one per route, stored in SharedPreferences (`DepartureAlertStore`) and
  fired by AlarmManager - exact where allowed (`USE_EXACT_ALARM` on 13+, `SCHEDULE_EXACT_ALARM`
  on 12), otherwise within a minute. `DepartureAlertReceiver` re-checks the connection with live
  data (`EstimationRepository.estimateFor`, 8s budget inside the broadcast): if the train is
  delayed so that "leave now" would be 2+ minutes early it quietly re-arms for the new time; if
  the trip ids differ from when the alert was set it says the connection changed. Alerts are
  re-armed on boot, app update and app start.
- **Widgets** (`widget/`): two kinds, plain RemoteViews, both refreshed by one WorkManager
  worker (`RouteWidgetWorker`) - every 15 minutes, a minute after the earliest shown connection
  can no longer be caught, on pin changes, after an alert fires, and from either refresh button.
  Each route is estimated once however many widgets show it. Times only, no countdown: a
  countdown would be stale between updates.
  - **Route widget** (`RouteWidgetProvider`): one route, chosen when the widget is placed
    (`RouteWidgetConfigureActivity`, `widgetFeatures="reconfigurable"` so the launcher's widget
    settings reopen it). The choice per app widget id is in SharedPreferences
    (`WidgetRouteStore`); no entry or "First favourite" follows the first pinned route, which is
    what widgets placed before this existed keep doing. A chosen route that was deleted shows a
    "tap to choose another" message rather than silently switching.
  - **Favourites widget** (`FavouritesWidgetProvider`): every pinned route. On Android 12+ a
    scrolling `ListView` filled with `RemoteCollectionItems` (no RemoteViewsService); rows open
    their route through a mutable template intent plus `MainActivity.routeFillInIntent`. On
    Android 9-11 a fixed `LinearLayout` of up to 6 rows with "+N more".
  - Both render `WidgetRouteRow`s (`WidgetRows.rowFor`, tested): leave-by and arrival at the
    door with addresses, the train's own times otherwise.
  - Each widget's "open route" PendingIntent needs its own request code (the app widget id /
    route id): with a shared one, `FLAG_UPDATE_CURRENT` makes every widget open the same route.
- **Notifications and the widget open a route** through `MainActivity.openRouteIntent`, which
  `AppNavHost` turns into a navigation to that route's estimate.

### Overnight batch
- **Cancellations**: `LiveDelayLookup` returns a `LiveStatus` (delay + cancelled). The engine
  skips a cancelled departure and takes the next (up to 6 in a row), recording them in
  `LegEstimate.cancelledDeparturesSkipped`; the UI names each skipped train.
- **Matching rules live in `MvgMatching`** (pure, tested against a recorded response in
  `app/src/test/resources/mvg/`). If MVG changes its format, `MvgMatchingTest` should fail first.
- **Notices, platforms and arrival delay** come from the same journey-planner part as the
  per-stop delays (`LegLiveDetail`), passed to leg cards through a CompositionLocal.
- **Walk from here** uses MVG's `routes` with `originLatitude/originLongitude` and
  `transportTypes=PEDESTRIAN`; it falls back to a straight line at 1.1 m/s.
- **Signing**: `app/keystore/debug.keystore` is the key the phone's install was signed with,
  committed on purpose so any machine builds an installable update. A release key goes in an
  uncommitted `keystore.properties` (storeFile, storePassword, keyAlias, keyPassword).
- **Release builds are minified** (`proguard-rules.pro`); verified to build, not yet run on a device.

### Addresses
- **Stored on the route** as nullable `start*`/`finish*` columns on `preferred_routes`
  (schema 6), mapped to `RouteEndpoint`. Each stores its walk (minutes, metres, whether MVG
  routed it) and `walkStopId`, the stop it was measured for: a walk for a different stop is
  ignored (`walkMinutesFor`), so changing the first/last leg can't leave a wrong walk in use.
- **Walks are measured on save** (`EstimationRepository.withEndpointWalks`, MVG `routes` with
  coordinates and `transportTypes=PEDESTRIAN`), else a straight line at 1.1 m/s. The estimate
  screen re-measures straight-line or stale walks when it opens and stores the result. MVG also
  answers walking queries with a TAXI journey; `MvgJourneys.walkFrom` takes the walking-only one.
- **Map walks start at the drawn line, not the station** (`endpointWalkPaths`): MVG's walk
  from a station id starts at the station's centre, which can be out in the road (Gertrud-Grunow-
  Straße: ~35m from where bus 50 stops) and double back, so the walk hung off the line. The walk
  is now asked for from where the first/last leg's drawn line starts/ends (the real platform once
  the geometry is MVG's), re-routed when that point moves, and pinned to both ends by
  `RouteGeometry.connectWalk`. Its minutes/metres replace the save-time ones (75m / 2 min there,
  not 57m / 1 min) and sit beside the cached path as `<file>.meta`.
- **Door-to-door maths is `DoorToDoor`** (pure, tested): leave by = first departure - walk -
  first leg's boarding buffer; at door = last arrival + walk; `estimateNow` starts the search at
  now + walk so a train you can't reach on foot isn't offered. Alerts and the widget's roll-over
  use `setOffTime` (leave-by, else the departure).
- **Planning with an address uses MVG's planner** (`RoutePlanningRepository.planBetween`), not
  the timetable's CSA, which only knows stations. Its rides become legs: MVG station ids are the
  GTFS station ids and its line labels the GTFS short names, so the usual save-time line check
  still applies. MVG plans can change between *different* stations on foot (Frankfurter Ring ->
  Korbinianplatz); the legs model already handles that as a walking transfer.
- **Address search** is MVG `locations` with `locationTypes=ADDRESS,POI`, debounced 350ms;
  address results have no `globalId` (now optional in `MvgLocation`). Saved addresses keep their
  coordinates, so estimates work offline; only searching needs the network.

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
