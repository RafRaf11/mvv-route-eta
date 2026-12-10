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
- **Several lines per leg** (`Leg.extraLines`, not yet confirmed on a device): a leg can name
  more than one line for the same hop (bus 50 and 150 over a shared stretch) and the estimate
  takes whichever leaves first, naming the line it actually picked. See "Lines per leg" below.
- **Map**: real line paths and walking paths from MVG's route planner, stop dots snapped onto the
  lines, station names only when zoomed in, standard OSM tiles.
- **Look**: blue/slate palette sampled from the official app; new launcher icon.
- **Data safety**: Room migrations replace the destructive fallback (see below).
- **Favourites, departure alerts and a home-screen widget** (not yet confirmed on a device).
- **Two widgets** (confirmed on a device): a route widget that asks which route to
  show, and a favourites widget listing every pinned route.
- **Next batch** (not yet confirmed on a device): saved places, repeating alerts, a countdown
  in the widgets, using a picked alternative for a trip, backup export/import, and a small
  release build that installs over the debug one.
- **Overnight batch** (confirmed on a device): cancelled trains skipped with a note,
  MVG disruption notes as amber chips, platform numbers, live arrival delay at the final stop,
  Earlier/Later in the route planner, walk from your location to the first stop, alternative
  onward connections from each change, MVG matching tests, minified release build, a pinned
  debug signing key, and no compiler warnings.

- **The way back, arrive by, delay history** (confirmed on a device): a route can be
  reversed into a new one from its menu in the list; "Arrive by..." finds the latest connection
  that still gets there by a given time; and how late departures really were is recorded locally
  and summarised per route and per leg. See "The way back, arrive by and delay history" below.

- **Start and finish addresses** (confirmed on a device, apart from alerts and the widget with
  an address): door-to-door estimates from a street address to a street address, see
  "Addresses" below.

Confirmed on a device: real U-Bahn/S-Bahn/bus paths, walking paths, snapped stops, the map style,
no freeze when expanding stops, and the overnight batch. 269 unit tests pass; CI (`.github/workflows/ci.yml`) runs them
plus lint, the debug and release builds, and (on an emulator) the migration test on every push.

- **Tooling and code health** (Nov 2026, build 1.1.120 confirmed on a device): README, version
  catalog, Dependabot, CI with lint + release build + emulator migration test, version code
  from the commit count, Gradle 9.8 / AGP 9.5 / compileSdk 37 / Kotlin 2.4 / OkHttp 5, lint down
  to two deliberate warnings, real plurals, calendar button removed. See CHANGELOG 39-43 and
  "Build, CI and workflow" below.

## 1. Still to verify on a device

- [x] Earlier / Later buttons step correctly, including across midnight
- [x] A saved "S-Bahn" route shows different S lines and their live delays
- [x] Locate button: permission prompt, blue dot, recentre; message when no fix is available
- [x] Share sheet hand-off
- [x] Dark / light / system toggle, including status- and navigation-bar icon contrast
- [x] Pinning: star in the list and on the estimate screen; pinned routes sort first
- [x] "Create the way back" produces a route that really works in the other direction,
      including the changes and the start/finish addresses
- [x] "Arrive by" picks a connection that arrives in time, and says so clearly when none does
- [ ] Delay history fills up over a few days and the numbers look believable (the screen
      itself works; this one can only be judged after a week of normal use)
- [ ] Departure alert: permission prompt, notification on time, moves later when delayed,
      "connection changed" when a later leg is a different trip, survives a reboot
- [x] Widget: shows the first pinned route, refresh button, rolls on after departure,
      tap opens the route
- [x] Route widget: placing one asks for the route; two widgets show two different routes and
      each opens its own; long-press > widget settings changes it; an old widget keeps showing
      the first favourite
- [x] Favourites widget: lists every pinned route, scrolls when there are more than fit, rows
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
- [x] Widget shows "Leave HH:mm" for a route with a start address
- [ ] Alert with a start address fires N min before *leaving home*
- [x] Postcodes: "Hauptstraße 1, 85748" finds the Garching one; suggestions show postcode and
      town; a newly saved place's address includes the postcode
- [x] Saved places: "Save as a place…" under a chosen address; typing "Home" offers it first in
      the address fields and "Find fastest route"; Settings lists, adds and deletes them;
      existing routes survive the schema 6 -> 7 upgrade
- [ ] Repeating alert: pick Weekdays, the toast names the first day/time; it fires on the next
      chosen day, and again the day after; the dialog shows "Repeating alert: every Mon–Fri ..."
- [x] Widget countdown: "Leave in mm:ss" / "Departs in mm:ss" ticks in both widgets and hides
      once the time has passed
- [ ] Alternative: "Use for this trip" replaces the legs from that change, with the banner;
      "Back to saved route", Refresh, Earlier and Later return to the saved route
- [x] Backup: Export saves a .json file; Import into the same app skips everything as a
      duplicate; after deleting a route, Import brings it back with its pin and addresses
- [x] Several lines per leg: "Also take another line" on the Gertrud-Grunow-Straße -> Alte Heide
      leg offers 150 next to 50; both badges show in the route list; the estimate takes whichever
      leaves first and names that line (badge, map colour, widget, alert and "share" text);
      existing routes survive the schema 7 -> 8 upgrade
- [x] Release build (`app-release.apk`, ~4.5 MB) installs over the debug one and keeps routes;
      every screen opens (it's minified, so a missing keep rule would crash on first use)
- [ ] Route health: "Home to Work" (with the "U" shuttle) shows "Line U (Goetheplatz –
      Implerstraße) runs only until 26 Nov · hardly runs on ..."; "Plan again" opens the editor
      with Home and Work filled in and the search running; saving keeps the favourite
- [ ] Walking pace: Slow makes "Leave by" earlier and walks longer; widgets follow
- [x] "From here": after it, the estimate only offers trains reachable from your position
- [x] Alternative "Save as route": the new route appears in the list with the alternative's
      legs and the same addresses; the old route is unchanged
- [ ] Weekday-only buses no longer show "hardly runs on Sat, Sun"
- [x] Language: Settings > Language > Deutsch switches every screen, the widgets and alerts;
      System follows the phone again; the phone's App languages settings show the same choice
- [ ] German texts read naturally (spot-check estimate, editor, alerts, widgets)
- [x] Route list: swipe right edits, swipe left deletes with Undo
- [x] Route list: drag ≡ to reorder within favourites / the others; the order stays
- [x] Long-press the app icon: a shortcut per favourite, opening that route
- [x] Dark map in dark mode looks right (water blue, labels readable); Settings switch turns it off
- [ ] targetSdk 37: alerts, both widgets, location and the share sheet still work on Android 17
- [x] Live trip: the train button asks for notifications, the notification's text and bar move
      every 10 seconds and keep moving with the screen off, the "updated" time stays current,
      Stop and arrival remove it. On a Galaxy S23 (One UI 9, Android 17) it shows as
      a normal notification but is not promoted: the app never appears under Live notifications
- [x] Refresh on the estimate screen updates the connection shown without jumping to a later one
- [x] Tapping an alternative connection anywhere on its row switches the trip to it
- [x] Earlier / Later in the alternatives sheet page through the onward connections
- [x] While following a trip, changing the connection on screen moves the notification with it,
      including onto an alternative, and it keeps updating afterwards
- [x] Settings shows "Downloaded N days ago" under the timetable
- [ ] A timetable in its last week (or past it) shows a red note in Settings and on the estimate
      screen
- [x] Live trip notification shows "· platform N" for the next train (where MVG has platforms)
- [ ] TalkBack reads line badges as "S-Bahn S1", "Bus 50"
- [x] "From here" still works after the `RouteMapRepository` split
- [ ] Map lines and address walks still drawn after the split
- [x] `./gradlew :app:connectedDebugAndroidTest` (the migration test) on an emulator - now runs in CI

## 2. Open work, roughly by value

Everything from the previous list is done (CHANGELOG 26-30). Publishing to the Play Store
was looked at and decided against: it would need a rebrand away from MVV, permission for or a
replacement of MVG's unofficial API, a map tile provider, a German translation and dropping
`USE_EXACT_ALARM`. The last small ideas are done too (CHANGELOG 31-34): German with a language setting, merging
legs when MVG says you stay on board, and UI tests on the JVM. Nothing is planned beyond the
device checks above.

Optional follow-ups: none left; the last ones are done (CHANGELOG 44-46).

### Open pull requests (as of 2026-12-07)

- **#1 Rank search results: Munich's stop first** (carried over from the private repo's
  #40): waiting for the owner to confirm on the phone that search ranks Munich's stop first
  and keeps addresses within MVV reach. Merge once confirmed.
- **#2 CI: allow starting a run by hand** (`workflow_dispatch`): waiting for the owner's OK.
- The archive repo `mvv-route-eta-private` still has five Dependabot PRs (#33, #36-#39).
  Nothing is developed there any more; close them, and let Dependabot raise the same bumps
  here if wanted.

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
- **A leg's further lines are one column**, `legs.extraLines`, comma-separated (schema 8). A
  child table would be correct and useless: the list is short and is only ever read and written
  with its leg. Line names contain no comma, so nothing is escaped; blanks are dropped on the
  way in and out, in `encodeExtraLines`/`decodeExtraLines`.
- **The delay history is its own table**, `leg_delay_observations` (schema 9), keyed unique on
  (`legId`, `scheduledDepartureEpochMillis`) so the same departure seen again replaces its row
  instead of being counted twice, and cascading from `legs` so deleting a route forgets its
  history. Written only as a by-product of live data an estimate had already fetched.
- **Recents live in SharedPreferences** (`RecentRoutePreferences`) - chosen before migrations
  existed. Fine to leave; new state can now go in Room.

### Lines per leg
- `Leg.lines` (main line first, then `extraLines`) is what the import, the live matching and the
  badges work from; `Leg.lineShortName` stays the leg's name and its fallback. Read a leg's lines
  through `lines`, never by touching `extraLines` directly.
- The import collects candidate trips for every one of a leg's lines and stores the line each
  trip runs in `leg_trip_candidates.lineShortName`. `LegEstimate.line` is that line, falling back
  to the leg's own - rows imported before schema 8 have it blank. Show `LegEstimate.line` on
  anything about a chosen departure, and `Leg.lineLabel` ("50/150") or `LegLineBadges` where no
  trip has been picked yet.
- `MvgMatching.transportTypeFor(lines, ...)` only filters the journey planner by mode when every
  line a leg accepts is the same mode. Mixing, say, a tram and a bus leaves it unfiltered, since
  filtering would hide one of the leg's own lines from the answer.
- An unrecognised line is reported per line, not per leg, so a typo in a second line still leaves
  the leg working on its first.

### The way back, arrive by and delay history
- **Reversing shifts the change buffers by one leg.** `Leg.minTransferMinutes` is the time
  needed at the stop the leg *boards* at, so it describes the change before it. Turn the route
  round and every change lands on the other of its two legs. `RouteReversal` does this; the
  first leg of the way back keeps the original first leg's buffer, which is the only one that
  isn't about a change at all ("time allowed to reach the first stop"). `RouteReversalTest`
  pins this down - it is the one part of reversing that isn't obvious.
- **The stored address walks survive reversing untouched.** A walk is keyed to a stop
  (`RouteEndpoint.walkStopId`); the old finish walk's stop is the new route's first board stop,
  and vice versa, so swapping start and finish keeps both valid. They are re-measured anyway,
  because a walk saved as a straight-line guess is worth routing properly.
- **Arrive-by scans forwards and stops at the first overshoot.** The estimation engine takes,
  per leg, the earliest reachable trip, so a later start never produces an earlier arrival:
  the first connection that misses the deadline means every later one does too. Without that
  property this would need a backwards scan. The deadline is measured at the finish address
  when the route has one, walk included, since that is where the rider actually has to be.
  When nothing arrives in time the earliest connection is returned with `makesIt = false`,
  rather than nothing - "you can't make it, and here is how late you'd be" is the useful answer.
- **The delay history is a by-product, never a new request.** `DelayHistoryRepository.record`
  is called from the live pass of `estimateWithLive`, inside `runCatching` so a failure can
  never fail an estimate. Only departures within `DELAY_RECORD_WINDOW_MINUTES` (30) of now are
  recorded: further ahead a live delay is still a forecast and would be rewritten several times
  before the train left, so it would measure how early the app was opened rather than how
  punctual the line is. Legs with no live data are skipped - "nothing known" is not an
  observation. Nothing is sent anywhere, and `DelayHistoryRepository` is passed to
  `EstimationRepository` as a nullable: left out (as in tests) nothing is recorded.
- **Cancellations are counted, not averaged.** A train that never ran wasn't infinitely late,
  so `DelayStats` keeps cancellations out of the delay figures and reports them separately.
  `DelayHistory.forRoute` summarises per travelling day over the legs seen that day rather than
  pooling every leg's observations, so a long route can't look punctual by having many fine
  legs; `DelayHistory.byLeg` is the per-leg view. Below `MIN_OBSERVATIONS_FOR_STATS` (3) the
  screen says so instead of dressing a couple of departures up as a percentage.

### Timetable files
- **`StopTimesIndex`** stores each trip's byte ranges in `stop_times.txt` as `stop_times.idx`,
  keyed on the file's size and modification time, so a new timetable download rebuilds it. It's
  built in the background at app start (`GtfsSyncRepository.warmUp`); any lookup before that
  waits for it. If it can't be built, lookups fall back to a full streaming pass.

### Following a trip
- **It is a foreground service** (`LiveTripService`), not alarms. Alarms were tried first and
  failed twice over on a real phone: `setExactAndAllowWhileIdle` is rate-limited once the device
  is in Doze, so a pocketed phone saw a "live" notification up to ten minutes stale; and each
  tick only armed the next one once it had finished, so one tick whose process was killed
  mid-flight (a `goAsync` broadcast only holds the process for a few seconds) stopped the trip
  updating for good. Don't go back to alarms for this.
- **The anchor never moves on its own.** Each tick re-plans the saved route from the departure
  stored when Follow was pressed (`live_trip` prefs), not from the previous tick's result - the
  latter made the anchor a ratchet, so one re-plan that landed elsewhere switched the followed
  connection permanently. `FollowedTrip.reconcile` then decides what the result is: the same
  departure, the replacement for a departure live data reported cancelled (adopted, stored, and
  named in the notification text), or something unrelated, which is dropped. Only
  `start`/`retargetIfFollowing` - the rider's own actions - may change what is followed.
- **The tick is 10 seconds, the network is not.** The loop only rebuilds the notification;
  `EstimationRepository`'s own 30-second cache decides when MVG is actually re-asked, so the
  countdown is smooth without polling an unofficial API six times a minute. Changing
  `LiveTripService.TICK_MILLIS` changes only the redraw rate.
- **`specialUse` is the foreground-service type.** Nothing in the official list describes
  following a journey you are already on. The app is sideloaded, so Play's review of that type
  doesn't apply; if it is ever published, this needs revisiting.
- **A reboot or app update drops the followed trip.** A foreground service may not be started
  from `BOOT_COMPLETED` or `MY_PACKAGE_REPLACED`, and a notification that cannot update itself
  is worse than none. By the time a phone has restarted the trip is over anyway.
- **What is followed is the connection on screen, not the route.** `retargetIfFollowing` is
  called from `EstimateViewModel.showResult`, so Later/Earlier/refresh/alternative all move the
  notification with them. Before that it only stored a route id and a departure, and would
  happily describe a trip the screen had left behind.
- **An alternative cannot be re-planned, only re-asked.** Its legs are MVG's rides with negative
  ids and no rows in `leg_trip_candidates`, so `estimateFor` has nothing to work from and would
  silently answer with the saved route. `RouteEstimate.followsSavedRoute` picks the path and
  `EstimationRepository.refreshLiveTimes` handles that case through the journey planner. The
  in-memory `followedTrip` is what makes this possible; after a process kill only the saved
  route can be recovered from preferences, which is the accepted limit.
- **The countdown alone is ambiguous**, so the notification also carries the delay in minutes
  and the time it was last refreshed. A departure that keeps slipping holds "in 1 min" for
  minutes on end and looks exactly like a frozen notification - the bug report that led here.

### Alternatives sheet
- **Paged by departure time, not by offset.** MVG's planner only answers "ways on from this
  moment", so Earlier and Later move the moment: Later asks from a minute after the latest
  connection shown, Earlier from `ALTERNATIVES_STEP_MINUTES` before the earliest. There is no
  page number to keep.
- **Earlier has no floor, on purpose.** It once stopped at the moment the rider could first be
  at the stop. That is right if the sheet is only ever a way to catch something, but it is also
  opened from a train already being ridden, to see which connection that is and what went
  before it - neither of which a page starting at the present can show. The step back is the
  page's own span, so pages join up on lines of any frequency.
- **A superseded page must not land.** `alternativesRequest` is bumped per page and checked
  before writing, because a slow earlier request returning after a newer one would otherwise
  replace the page on screen with the wrong one.

### Live data
- **"Now" re-plans, "Refresh" doesn't.** `estimateNow` moves the lower bound to the present, so
  a delay that has grown since the screen was drawn can push it to a later connection - right
  while you are still choosing, wrong once you are on your way to a train you mean to catch.
  `EstimateViewModel.refresh` re-runs `estimateFor` on the departure already shown, after
  `invalidateLiveCaches()` so the 30-second reuse that normally serves Earlier/Later doesn't
  answer an explicit refresh with what it already had.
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
- **Map tiles are plain OSM** in light mode. CARTO's basemaps now require an API key. In dark mode
  a hue-keeping filter darkens them (`MapTileFilters`: invert, rotate hues back by 180°, take out
  most colour, pull toward the app's slate - worked out on real Munich tiles; the earlier
  greyscale filter that "looked wrong" flattened everything to grey). Settings > Appearance >
  Dark map turns it off; lines get a dark edge on it instead of a white one.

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
  committed on purpose so any machine builds an installable update. The release build is
  signed with it too unless an uncommitted `keystore.properties` (storeFile, storePassword,
  keyAlias, keyPassword) names a real release key - so the minified release APK installs as an
  update over the debug one. A different key would need an uninstall: export a backup first.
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

### Saved places, repeating alerts, alternatives, backup
- **Saved places** are a Room table (`saved_places`, schema 7, `MIGRATION_6_7`). Used as a
  route's start or finish they're copied into the route labelled with the place's *name*
  ("Leave Home by"), so renaming or deleting a place doesn't change saved routes. Suggestions:
  saved places first and at once (local), then MVG addresses after the 350ms debounce.
- **Postcodes in address search** (`AddressQuery`): MVG finds "Hauptstraße 1" but nothing for
  "Hauptstraße 1, 85748 Garching". So a postcode (5 digits) and a town typed after the house
  number are split off, only street + number go to MVG - asking for `ADDRESS` only, which returns
  40+ results instead of a handful mixed with POIs - and the results are filtered locally.
  Suggestions show "80687 München" under each address; a saved place keeps the full address
  with postcode. Places saved before this keep the address they were saved with.
- **Repeating alerts** are ordinary `DepartureAlert`s with `repeatDays` (ISO numbers) and
  `repeatAt` ("07:42", the first connection at or after it); old stored alerts decode as
  one-off. After firing, the next chosen day is armed by `RecurringAlerts.nextOf` *without* a
  timetable lookup - that day's time minus lead, walk and boarding buffer - because the
  broadcast has ~10 seconds. Its `tripIds` are empty until it fires, which (a) makes
  "connection changed" impossible for that occurrence and (b) lets the existing "train is
  later, re-arm quietly" path pin the trips. A repeating alert more than 5 minutes late (phone
  off) just moves on; `rescheduleAll` keeps repeating alerts however stale.
- **Widget countdown** is a RemoteViews `Chronometer` in count-down mode on the
  elapsed-realtime clock (`WidgetText.bindCountdown`), counting to `setOffEpochMillis`.
- **A used alternative** (`AlternativePlan`) replaces the estimate's legs from the change on
  with MVG rides; their trip ids start with `mvg-alt:` and leg ids are negative, so nothing
  treats them as saved legs. The map falls back to MVG paths / straight hops for them (no GTFS
  trip), stop lists come from MVG's intermediate stops. Any new estimate (Refresh, Earlier,
  Later) clears it; the saved route is never changed.
- **Backup** (`data/backup/`): JSON with a `format` name and `version`; ids and timetable
  matches are left out and rebuilt. Import adds, skipping routes with the same name and legs and
  places with the same name and coordinates. A newer `version` is refused.

### Route health
- **Temporary lines**: the MVV feed has lines that exist only for a while, e.g. "U", a
  construction shuttle Goetheplatz - Implerstraße (Mon-Thu and Sundays until 26 Nov 2026, a few
  trips Fri/Sat). The planner happily builds them into a route ("U6 › U › U6"), which then stops
  working. `RouteHealth.check` (pure, tested) looks at each saved leg's stored trips against the
  service calendar: a last trip clearly before the feed ends (within 60 days) -> "runs only
  until 26 Nov"; a day in the coming week with under a quarter of the busiest day's trips ->
  "hardly runs on Sat"; nothing left -> "no more trips". The estimate shows these with "Plan
  again", which also appears when a route finds no connection.
- **Plan again** opens the editor (`routeEdit/{id}?replan=true`) with the planner set to the
  route's start address or first stop and finish address or last stop, and searches at once.
  Saving keeps the route's id, so its favourite and alerts stay.

### Walking pace, walks from here, saving alternatives, tests
- **Walking pace** (`WalkingPace`, Settings): walk times are *stored* at MVG's average pace and
  *scaled when read* - in `RouteEndpoint.walkMinutesFor`, `legTransfer` and
  `EstimationRepository.walkFromHere` - so every user of them (estimate, "leave by", widgets,
  alerts, repeating alerts) follows the setting without re-measuring. `WalkingPace.current` is a
  process-wide value set by `WalkingPreferences` when the container is created, which also
  covers widget workers and alarm receivers.
- **"From here" feeds "now"**: once the walk from the user's position is known, the estimate
  searches again from now + that walk (`estimateNow(..., walkFromHereMinutes)`), taking
  priority over a saved start address.
- **Save as route** (from the alternative banner) saves the legs on screen - kept saved legs
  plus the alternative's MVG rides - as a new route, re-measuring address walks and matching it
  against the timetable like a normal save.
- **Weekend-only thin service isn't reported** for lines that keep running: that's just a
  weekday line. Thin weekdays, and thin days of an ending line, still are.
- **Robolectric tests** (`RepositoryDatabaseTest`) run the repositories against an in-memory
  Room database on the JVM, with MVG pointed at a closed port. Robolectric downloads an Android
  runtime jar on first run, so the first test run needs network access.

### Language, leg merging, UI tests
- **Text lives in resources**: ViewModels have no Context, so their messages go through
  `ui.Strings` (from `AppContainer.strings`, the Application's resources). Nothing user-visible
  is written in Kotlin; new text goes into both `values/strings.xml` and
  `values-de/strings.xml` with the same placeholders.
- **Language** (`data/preferences/AppLanguage.kt`): on Android 13+ the system per-app language
  (`LocaleManager` + `res/xml/locales_config.xml`), which Android applies to everything and
  stores itself; before 13 a stored tag applied in `attachBaseContext` of the Application,
  `MainActivity` and the widget chooser. Day names and dates in Compose use
  `LocalConfiguration`'s locale so they follow a change.
- **Leg merging**: only when an MVG part has `noChangeRequired` and the same line as the ride
  before it (`MvgJourneys.journeyFrom`). In practice MVG rarely sets it - "S2 › S2" via Dachau
  to Altomünster is a real change - and the timetable search already joins pieces of the same
  trip; the MVV feed has no `block_id`, so through-running under a new trip can't be seen.
- **UI tests** (`AppUiTest`, `AppUiGermanTest`): the real `MainActivity` on Robolectric with
  Compose's test rule, on a fresh install - route list, editor, settings, walking pace, and
  the German texts with `@Config(qualifiers = "de")`.

### Route list gestures, order and shortcuts
- **Swipe** right = edit, left = delete with "Undo": the route is hidden at once and deleted
  after the undo window (`RouteListViewModel.requestDelete`), committed from an app-wide scope
  so leaving the screen still deletes it.
- **Order** is `preferred_routes.position`, set by dragging the ≡ handle (`RouteOrder.move`,
  `PreferredRouteDao.setOrder`). Favourites still sort first, so a route only moves within its
  group. The screen shows its own dragged copy until the database list matches it.
- **Shortcuts** (`shortcuts/FavouriteShortcuts`): up to four dynamic shortcuts, one per
  favourite in list order, rebuilt from the Application whenever the routes change.
- **ViewModel state used in `init` must be declared above it**: a collector started in `init`
  runs on Main.immediate and can write before later properties exist (a crash opening the
  editor, caught in CI).

### Build, CI and workflow
- **Versions live in `gradle/libs.versions.toml`.** Dependabot (`.github/dependabot.yml`) opens
  update PRs weekly (Gradle) and monthly (Actions). Updates that depend on each other (Gradle,
  AGP, compileSdk, androidx) fail CI one by one; land them together in one branch, as #20 did.
- **Version code = git commit count** (`app/build.gradle.kts`), name `1.1.<count>`, so every
  newer build installs as an update. Build from a full clone; CI checks out with
  `fetch-depth: 0`. Release builds use the pinned debug key unless `keystore.properties` exists.
- **AGP 9 compiles Kotlin itself**: there is no `org.jetbrains.kotlin.android` plugin, and adding
  it back breaks the build. The SDK package for API 37 is named `platforms;android-37.0`.
- **CI** (`.github/workflows/ci.yml`): job `test` checks the Gradle wrapper, runs unit tests,
  lint, debug and release builds; job `migration-test` runs `connectedDebugAndroidTest` on an
  API 34 emulator. That job first deletes unused toolchains, because the runner otherwise lacks
  disk for the emulator, and gives the emulator a 2 GB disk.
- **Lint** fails on errors only. Deliberate exceptions are marked where they occur
  (`tools:ignore`, `@Suppress`) or in `app/lint.xml` / the `lint {}` block, each with a reason.
  Two warnings remain on purpose: targetSdk (see open work) and the `-v26` icon folder, which
  adaptive icons need.
- **One HTTP User-Agent** (`data/HttpUserAgent.kt`, includes the app version) for MVG, GTFS,
  OSRM, Overpass and the OSM tiles.
- **Plural text** goes through `<plurals>` in both languages; ViewModels use
  `Strings.quantity(...)`.
- **Working with Claude Code**: changes go on a branch; once the owner confirms on the phone that
  a feature works, Claude opens a PR and merges it after CI passes. `.claude/settings.json`
  allows the merge call. See `CLAUDE.md`.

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

```bash
./gradlew :app:assembleRelease
```

The second needs a connected phone or emulator. `./gradlew :app:lintDebug` runs lint. All need
an Android SDK (platform 37, build-tools 36.0.0) via `local.properties` -> `sdk.dir`, and JDK 17+. The debug APK lands in
`app/build/outputs/apk/debug/app-debug.apk`, the minified release one (signed with the pinned
key, installs over it) in `app/build/outputs/apk/release/app-release.apk`.
