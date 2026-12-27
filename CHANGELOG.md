# MVV Route ETA — Project Documentation

A native Android app (Kotlin, Jetpack Compose) that gives a time estimate for a **known, fixed
route** through the MVV (Munich) transit network — the thing the official MVV-App doesn't do well,
since it insists on recomputing its own (sometimes worse) route every time. Styled to visually
match the official MVV-App.

## Why this exists

The user found that MVV's own app sometimes recommends routes with more transfers and longer
total time than a route they already know works. This app lets them define that known route once
(an ordered list of "board stop → line → alight stop" legs) and get an accurate ETA for it,
optionally adjusted with live delay data.

## Architecture

- **UI**: Jetpack Compose, Material3, single-Activity app with a Navigation-Compose graph.
  Bottom tab bar (Routes / Settings) for the two top-level screens; Route Edit and Estimate are
  push-navigation screens on top.
- **Data layer**: Room (SQLite) for local storage; a hand-written streaming CSV parser for GTFS
  files (no full-file buffering — matters because `stop_times.txt` is ~260MB).
- **No backend server** — everything runs on-device. The app talks directly to:
  1. MVV's official GTFS static timetable feed (download URL in `GtfsDownloader.kt`).
  2. MVG's **unofficial** live-departures API (`www.mvg.de/api/bgw-pt/v3`) — not documented, not
     guaranteed stable; the app always degrades gracefully to schedule-only if it fails.
  3. OpenStreetMap tiles (osmdroid), OSM route relations via the **Overpass API** (real line
     geometry for every mode) and **OSRM**'s public demo server (road fallback for buses). All
     free community services with no uptime guarantee; every failure falls back to straight lines.
- **Open work and the reasoning behind non-obvious decisions** live in [`ROADMAP.md`](ROADMAP.md) -
  read that before changing the database, the map geometry or the estimate loading flow.
- **Domain logic is pure Kotlin** and unit-tested without needing an Android emulator:
  `RouteEstimationEngine` (chains fixed legs, re-picks a trip if a live delay breaks a connection)
  and `ConnectionScanRouter` (a from-scratch implementation of the Connection Scan Algorithm for
  "find the fastest route" when the user doesn't specify legs themselves).

## Feature history

1. **Core app**: define a route as an ordered list of legs (board stop / line / alight stop,
   autocompleted against the downloaded timetable); get a live-delay-adjusted ETA.
2. **GTFS import pipeline**: targeted (not full-feed) parsing — only lines/stops the user's routes
   actually use get pulled out of the ~2.33M-row `stop_times.txt`.
3. **Bug fixes from real-world testing**:
   - Stop-name resolution now falls back to an exact/unique match at save time, so a missed
     dropdown tap (or keyboard autocorrect re-editing a field right after a tap) doesn't silently
     leave a blank stop ID.
   - The app now blocks route creation with a clear message if the timetable hasn't been
     downloaded yet, instead of letting you fill in a form that could never save correctly.
   - Line-name matching is now case-insensitive with a fallback, and any line that still doesn't
     match a real GTFS route is reported by name at save time (previously failed silently, only
     surfacing later as a vague "no departure found").
   - Each leg's board-stop selection now shows line-name **suggestions** limited to lines that
     actually serve that stop (precomputed once per feed import, not a live query).
   - A new leg's board stop now auto-fills from the previous leg's alight stop.
4. **"Find fastest route" planner**: pick just an origin and destination and the app searches the
   *entire* network for the fastest connection (unlimited transfers, same-station transfers only,
   same-day), then fills in the discovered legs for review — same underlying leg-matching/ETA
   machinery as a hand-built route from then on.
5. **Performance fix**: the GTFS CSV parser was reading its input `Reader` one character at a time,
   which is a classic JVM slow path (each single-char read is a synchronized call — ~262 million
   of them for the full timetable file). Switched to bulk buffered reads: **measured 4.3x faster**
   (14.7s → 3.4s parsing the real 260MB file on a desktop-class CPU) — this is what "Save route"
   and "Update timetable" both bottleneck on.
6. **Visual redesign to match the official MVV-App**: pixel-sampled the real app's colors directly
   from user-provided screenshots (not guessed) — green `#C0D101` and navy `#00355C` now drive the
   whole theme. Colored line badges throughout, using real GTFS `route_color` data where the feed
   actually has it (verified exact-match for at least one regional bus line) and verified/reasoned
   built-in colors otherwise (see `LineColors.kt` for exactly which colors are verified vs.
   best-effort). Bottom tab bar styled to match.
7. **Route map view**: after a successful ETA search, a pannable OpenStreetMap-tile map appears
   showing the journey as colored lines with stop markers, auto-zoomed to fit. Uses osmdroid (free,
   no API key — same underlying map data source the official app's own attribution credits).
8. **App-quality pass**: a dedicated adaptive app icon (brand green/navy, replacing the generic
   system icon); every hardcoded UI string moved to `strings.xml`; a single shared `OkHttpClient`
   instead of each network caller constructing its own; "Update timetable" now does a cheap HEAD
   check first and skips the ~260MB download+parse entirely when the feed hasn't changed, with a
   live per-step status message during the ones that do run; "Find fastest route" caches its
   parsed per-day connection graph instead of re-streaming `stop_times.txt` on every search; a
   typed `GtfsDownloadException` replaces a plain `IllegalStateException`; and a GitHub Actions
   workflow now runs the unit test suite and a debug build on every push/PR.
9. **Route map overhaul**: the map thumbnail moved to the end of the leg list, shrunk, and gained
   a tap-to-expand full-screen view; every real stop a leg's chosen trip calls at (not just
   board/alight) is now resolved, drawn, and labeled with its station name; bus legs are
   additionally road-snapped via OSRM's public demo server (rail/tram never are - see Known
   limitations); and the map now shows the required OpenStreetMap tile attribution it was
   missing before.
10. **Trip-planner redesign** (phased, from a request to look/work more like the mainstream
    transit apps): a Settings > Appearance light/dark/system toggle (keeping this app's own
    green/navy identity in both, rather than adopting a generic dark palette) and pill-shaped
    line badges; a merged from/to search box with a swap button; estimate legs redrawn as
    timeline cards (vertical rail, stop names with right-aligned times, delays shown as a colored
    time with the scheduled one struck through, "N stops · M min"); and **multiple departure
    options** - `ConnectionScanRouter.findJourneys()` re-scans the (once-sorted) connection list
    for the fastest route leaving after each previous option departs, so alternatives differ in
    lines and transfers the way the timetable actually offers them, not just in time. Tapping an
    option fills its legs in. Each leg also lists the stops it passes through, expandable from its
    "N stops · M min" row - the times come from the same trip stop sequence the map already
    resolves, anchored on the boarding call so past-midnight stops land on the right day.
11. **Transfers, recents and the expanded map**: the gap between two legs is now shown as its own
    row - where you change, the walk (straight-line distance at a deliberately slow 1.1 m/s,
    rounded up) and the slack left over, flagging tight changes and ones the walk can't actually
    be made in; the math is pure Kotlin in `LegTransfer`, so it's unit-tested without Room.
    The route list surfaces the last three routes opened, kept in SharedPreferences rather than a
    Room column *specifically* to avoid a schema bump, which under
    `fallbackToDestructiveMigration` would wipe every saved route and the timetable with it.
    Expanding the map now opens it full-screen with the itinerary in a sheet that drags up over
    it, plus a locate button that shows a "you are here" dot - location is read only on tap, asks
    for permission only then, and the map is fully usable without it. The summary counts down to
    departure, and the journey can be shared as plain text or sent to the device calendar.
12. **Real line paths, earlier/later, faster loading**: map geometry now comes from OpenStreetMap
    route relations for every mode (OSRM only as a bus fallback, straight hops last); the
    estimate screen has Earlier/Later buttons stepping to adjacent connections; and the times
    show immediately while the map and stop lists load behind them, with per-leg geometry
    lookups running in parallel and stale searches cancelled.

13. **First on-device feedback round**: a byte-offset index of `stop_times.txt`
    (`StopTimesIndex`, saved as `stop_times.idx` and built in the background at app start) makes
    saving a route and loading a leg's stops read only the needed trips instead of all ~260MB.
    The estimate screen now shows timetable times and stops first and adds live delays after;
    every leg's live departures are requested in parallel with short timeouts. A general
    "S-Bahn" line (`ANY_SBAHN`) matches any S line, offered where several S lines share a stop
    and applied automatically to planned Stammstrecke legs. Overpass gets longer timeouts,
    mirrors and serialized requests (the old 10s timeout and parallel requests were why rail lines
    stayed straight), and real alignments are saved to disk. Map station names appear only
    when zoomed in; dark mode gets a dark map. New blue/slate palette sampled from the
    official app replaces the lime green.

14. **Map paths, walks and data safety**: line paths and walking paths at each change now come
    from MVG's route planner; stop dots are snapped onto the drawn lines; plain OSM tiles; new
    launcher icon. Room migrations replace `fallbackToDestructiveMigration`, so app updates no
    longer wipe saved routes.

15. **Live data and everyday use**: the running S line on "S-Bahn" legs; live times per stop;
    delays shown as a red +N / green -N next to the timetable time; live data gathered per leg
    around its own time from two MVG sources. Favourites (pin with a star), departure alerts
    that re-check live data before firing, and a home-screen widget for the pinned route.

16. **Overnight batch**: cancelled trains skipped and named; MVG disruption notes, platform
    numbers and the live arrival delay on each leg; Earlier/Later in the route planner; walking
    time from your location to the first stop; alternative onward connections from each change;
    MVG matching tests against a recorded response; minified release build; committed debug
    signing key; deprecated APIs replaced.
17. **Start and finish addresses**: a route can start and/or finish at a street address
    (e.g. Musterstraße 12 -> Beispielweg 4), searched with MVG's address search.
    The walks to the first stop and from the last stop are measured with MVG's walking router
    when the route is saved (a straight line at 1.1 m/s when MVG can't be reached) and stored
    with it (schema 6, `MIGRATION_5_6`). The estimate shows "leave <address> by", "at
    <address>" and the door-to-door time; "now" only offers trains you can still walk to;
    the map draws both walks and marks the addresses; alerts, the widget, share and calendar
    use the door-to-door times. "Find fastest route" accepts addresses at either end too,
    planned by MVG's journey planner.
18. **Choosable and favourites widgets**: the route widget asks which route to show when it's
    placed (or "First favourite", what existing widgets keep doing) and can be changed from the
    launcher's widget settings, so several widgets can show different routes. A new
    "Favourites" widget lists the next connection of every pinned route; tap a row to open it.
19. **Saved places**: name an address ("Home", "Work") with "Save as a place…" or in Settings;
    saved places come first in the address fields and "Find fastest route" (schema 7).
20. **Repeating alerts**: an alert can repeat on chosen days (e.g. weekdays) for the first
    connection at or after a time, re-checking live data each time.
21. **Widget countdown**: both widgets tick down "Leave in mm:ss" / "Departs in mm:ss".
22. **Use a picked alternative**: "Use for this trip" in the alternatives sheet follows that
    connection from the change on, with a way back to the saved route.
23. **Backup and a small release build**: Settings > Backup exports routes and places to a file
    and imports them; the 4.5 MB minified release build is signed with the pinned key, so it
    installs over the debug build.
24. **Postcodes in address search**: type "Hauptstraße 1, 85748" (or a town) to pick the right
    one of many streets of that name; suggestions show postcode and town, and saved places keep
    the full address with postcode.
25. **Route health and "Plan again"**: the estimate warns when a leg's line only runs for a while
    longer or hardly runs on some days (e.g. the temporary "U" shuttle Goetheplatz - Implerstraße
    until 26 Nov), and "Plan again" - also shown when no connection is found - re-plans the
    route between the same start and finish.
26. **Quieter warnings**: lines that keep running but simply don't run at weekends are no longer
    flagged.
27. **Walking pace**: Settings > Walking pace (Slow, Relaxed, Normal, Brisk) scales every walk.
28. **"From here" counts**: after "From here" the estimate only offers trains you can still reach
    on foot from your position.
29. **Save an alternative as a route**: "Save as route" in the alternative banner keeps a better
    detour as a route of its own.
30. **Database tests**: the repositories are tested against a real in-memory Room database with
    Robolectric - saved routes with addresses, address walks offline, backup round trip, an
    estimate built from stored timetable matches, and the temporary-line warning.
31. **All text in resources**: messages written directly in Kotlin (errors, backup and timetable
    status, share text) moved into string resources.
32. **German**: a full German translation, and Settings > Language (System, English, Deutsch);
    on Android 13+ through the system's per-app language.
33. **Staying on board**: a planned leg continues instead of splitting when MVG says the rider
    stays in the same vehicle on the same line.
34. **UI tests on the JVM**: the app's screens are driven with Compose's test rule on
    Robolectric, in English and German, in every CI run.
35. **Estimate screen layout**: everything scrolls as one list, Earlier / Now / Later in one row,
    title at most two lines; no warning for lines that only end with the December timetable
    change.
36. **Swipe routes**: swipe right to edit, left to delete with Undo; badges wrap.
37. **Fix**: a crash opening the route editor (state written before it existed).
38. **Reorder, shortcuts, dark map**: drag routes by their handle; long-press the app icon for a
    shortcut to each favourite; a dark map in dark mode, switchable in Settings.
39. **No calendar button**: the estimate screen's "Add to calendar" action is removed; Share
    remains for sending the journey elsewhere.
40. **CI and project setup**: README; dependency versions in `gradle/libs.versions.toml`;
    Dependabot; CI validates the Gradle wrapper and runs lint, the release build and the Room
    migration test on an emulator; version code from the git commit count; one shared HTTP
    User-Agent; ViewModels let coroutine cancellation through; `EstimateScreen.kt` split into
    hand-offs, maps, alert dialog and alternatives dialog files.
41. **Toolchain upgrade**: Gradle 9.8, Android Gradle Plugin 9.5 (with its built-in Kotlin),
    compileSdk 37, Kotlin 2.4, KSP 2.3, OkHttp 5, current androidx and Compose.
42. **Lint clean-up**: "1 stop" / "1 Halt" and "2 routes, 1 place" use real plurals; the fused
    location provider is only asked for on Android 12+; KTX helpers; both languages kept in app
    bundles. Lint went from 35 warnings to 2 deliberate ones.
43. **Device checks**: release build, Earlier/Later, S-Bahn routes, locate, "From here", saving
    an alternative, language, reorder, shortcuts, dark map and Share confirmed on build 1.1.94/1.1.120.

44. **Android 17 / Live Updates**: targets Android 17 (targetSdk 37). New train button on the
    estimate screen ("Follow this trip live") posts an ongoing notification with a segmented
    progress bar (walks and waits grey, rides blue), "change to U3 at Hbf in
    4 min"-style text and a minutes chip; Android 16+ promotes it to a Live Update (status bar
    chip, lock screen). Refreshed with live data every minute by an exact alarm, re-armed after a
    reboot, removed 2 min after arrival or via its Stop button. Logic in `TripProgress` (tested),
    plumbing in `alerts/LiveTrip.kt`.

45. **Timetable age**: Settings shows when the timetable was downloaded ("Downloaded 12 days
    ago"); in its last week, and after it has run out, Settings and the estimate screen say so and
    point to "Update timetable". Logic in `TimetableAge` (tested).

46. **Accessibility, platforms, code split**: line badges read as "U-Bahn U2" / "Bus 50" to
    screen readers (`LineKind`, tested) and the walk icons in the summary as "then"; the live
    trip notification adds the platform to head for ("· platform 2"), fetched right after
    starting; the map and walking-path code moved out of `EstimationRepository` (~1,000 lines)
    into `RouteMapRepository`, with `EstimationRepository` delegating so callers are unchanged.
47. **A leg can accept several lines**: where two lines run the same stretch - bus 50 and 150
    between Gertrud-Grunow-Straße and Alte Heide, say - the leg can name both and the estimate
    takes whichever leaves first. The route editor has an "Also take another line" field per leg
    (suggesting only lines that serve the board stop and aren't on the leg already), and the
    extra lines show as removable chips. `Leg.extraLines` is stored as one comma-separated
    column (schema 8); the GTFS import gathers candidate trips for every named line and records
    which line each trip runs (`leg_trip_candidates.lineShortName`), so the estimate, the badges,
    the map colour, the widget and the departure alert all name the line actually being caught
    (`LegEstimate.line`), not the leg's first one. Live matching accepts a departure on any of
    the leg's lines, and the planner's mode filter is only applied when they are all the same
    mode. This generalises what "any S-Bahn" already did for the Stammstrecke. A line nobody
    recognises is reported on its own, so a typo in a second line doesn't condemn the leg.
48. **The way back, arriving by a time, and a delay history.** Three things a daily commute
    wants once the route itself works:
    - **The way back** (`RouteReversal`): a route's menu in the list has "Create the way back",
      which saves the same legs in the opposite order as a new route - stops swapped, lines
      kept, start and finish addresses exchanged. The change buffers move with the changes they
      belong to: a buffer is the time to make the connection at the leg it is stored on, so
      reversing shifts every one of them by a leg (the first leg of the way back keeps the
      original first leg's allowance, which plays the same "time to reach the first stop" role).
      The stored address walks still fit without being re-measured, because they are keyed to
      stops that come out the same way round - the walks are routed again anyway, since a
      straight-line guess is worth improving while we are there. The new route then imports its
      own GTFS trips, exactly as a hand-built one does. The list rows also gained an overflow
      menu (edit / way back / delete) so the swipe gestures are no longer the only way in.
    - **Arrive by** (`EstimationRepository.estimateArrivingBy`): "Arrive by…" under
      Earlier/Now/Later takes a time (today or tomorrow) and shows the *latest* connection that
      still gets there, with the slack left over - or, when nothing makes it, the earliest one
      with how late it would be. The deadline counts at the finish address when the route has
      one, walk included. The timetable is scanned forwards from the first catchable connection
      and the first overshoot ends the scan, which is sound because the engine's per-leg choice
      only ever moves later as the start does.
    - **Delay history** (`DelayHistoryRepository`, schema 9): whenever an estimate is looked at
      within half an hour of its departure, how late that departure actually was is written to
      `leg_delay_observations` - from live data the app had already fetched, never an extra
      request, and never leaving the phone. "Delay history" at the foot of the estimate screen
      shows punctuality, average and worst delay and cancellations, for the route and per leg.
      A departure seen twice replaces its own row rather than counting twice (unique index on
      leg + departure), cancellations are counted but kept out of the delay averages, and rows
      older than 120 days are dropped. The route's own figures are taken per travelling day over
      its legs, not by pooling every leg, so a four-leg route can't look punctual just because
      three of its legs were fine.

49. **Refresh, and a live trip that is actually live.** Two fixes to the same complaint - the
    times on screen not keeping up:
    - **Refresh** on the estimate screen re-estimates the connection already shown instead of
      re-planning from the present, which is what "Now" does and why a delay that had grown
      since the screen was drawn pushed it on to a later connection. It also drops the
      30-second live caches first, so the button really re-asks MVG rather than handing back
      what was already fetched. `DoorToDoor.arrivalAtDestination` now holds the "where the
      rider has to be" rule in one place, shared by the arrive-by search and the refreshed
      deadline banner.
    - **"Follow this trip" runs as a foreground service** (`LiveTripService`) instead of a
      chain of alarms, ticking every 10 seconds. The alarms had two failure modes on a real
      phone: `setExactAndAllowWhileIdle` is rate-limited once the device enters Doze, so the
      "live" notification could be ten minutes stale in a pocket, and because each tick only
      armed the next one at the end, a single tick whose process was killed mid-flight ended
      the chain for good - leaving a notification frozen at whatever it last said. A foreground
      service has neither problem. The tick only redraws; MVG is re-asked when the repository's
      own 30-second cache expires, so 10 seconds costs at most one fetch per stop per half
      minute. A reboot or app update now drops a followed trip rather than trying to resurrect
      it, since a foreground service may not be started from those broadcasts.
    - The notification **spells the delay out** ("departs in 1 min (5 late)") and carries the
      time it was last updated. A departure that keeps slipping holds its countdown at "in 1
      min" for minutes on end, which from the outside is indistinguishable from a notification
      that has stopped updating - which is exactly the doubt that sends you to the app to check.

50. **Tapping an alternative picks it.** The whole row in "Onward from ..." is the button now,
    rather than a separate "Use for this trip" link underneath it: the list is read by scanning
    times and lines, and having to come back down to a link to act on the one you just chose was
    a step for nothing. The label stays, because without it a tappable row reads as a list entry,
    but it is no longer a click target of its own and carries the row's accessibility click
    label instead. A cancelled connection, or one the planner returned no rides for, stays
    inert - there would be nothing to put on screen in its place.

51. **Earlier / Later in the alternatives sheet.** The onward connections are no longer a fixed
    first page of six: Earlier and Later step through them. Paging is by departure time rather
    than by a count, because that is what MVG's planner takes - it answers "ways on from this
    moment", so stepping means moving the moment. Later starts just after the latest connection
    shown; Earlier steps back half an hour, never past the point the rider could actually get
    to the stop, and is disabled on the first page for that reason. A page being fetched leaves
    the one on screen in place under a thin progress bar instead of blanking the sheet, and a
    slow page that has been superseded can no longer overwrite a newer one.

52. **The followed trip follows the screen.** The live-trip notification only ever knew a route
    id and a departure time, so changing the connection on screen - Later, Earlier, a refresh,
    or taking an alternative - left it describing whichever trip was showing when the train
    button was pressed. That is how it came to name a change ("change to 50 at Alte Heide") the
    screen no longer had. `LiveTripTracker.retargetIfFollowing` now re-points it at each new
    connection shown for the route being followed.
    A trip taken from the alternatives sheet also could not be kept up to date at all: its legs
    are MVG's rides with negative ids, so there are no stored timetable rows to re-plan from,
    and every refresh quietly fell back to the saved route. `EstimationRepository.refreshLiveTimes`
    refreshes exactly those rides from MVG's journey planner instead, adjusting each leg's
    arrival by its own delay rather than its boarding delay. `RouteEstimate.followsSavedRoute`
    picks the path, and `sameTripAs` keeps the notification from being redrawn for a connection
    it is already showing.

53. **Earlier in the alternatives sheet reaches into the past.** It used to stop at the moment
    the rider could first be at the stop, on the reasoning that a connection already gone can't
    be caught. But the sheet is also opened from a train you are sitting on, to see what you are
    actually riding and what ran just before it, and a page that starts at the present can show
    neither. Earlier now has no floor. The step back is the page's own span rather than a fixed
    half hour, so pages join up instead of skipping connections on a frequent line and repeating
    them on a sparse one.

54. **The followed trip stops drifting onto a later connection.** Every tick re-planned the
    saved route and then took whatever came back, anchoring the *next* tick on that result. So a
    single re-plan that landed on a different departure moved the anchor with it, and from then
    on the notification followed a connection the rider never chose - which is how it came to
    quietly show a later one. The anchor is now the departure stored when Follow was pressed,
    read back from storage every time, and a re-planned result is reconciled against it
    (`FollowedTrip.reconcile`): the same departure is used, a departure that replaced the chosen
    one because live data reported it cancelled is adopted *and* named in the notification
    ("08:09 cancelled - now ..."), and anything else is thrown away so the trip being followed
    stays on screen with its countdown running until the next tick.

55. **Search offers Munich's stop first.** Stations were listed alphabetically and only four
    were kept once addresses arrived, so "Marienplatz" showed Bad Aibling, Dorfen, Ebersberg and
    Freising, and Munich's own Marienplatz flashed up and vanished. Stations are now ranked by
    match (exact, then starts with, then a word starts with, then contains), Munich (`de:09162:`)
    ahead of other towns at the same match. Every typed word must appear, so "Marienplatz
    Freising" finds Freising's. Addresses list Munich first and drop places outside the MVV area
    (55 km from Marienplatz) unless a town or postcode was typed. `SearchRanking`, tested in
    `SearchRankingTest`.
56. **Widgets show the total travel time.** The lines row now ends with how long the ride takes
    ("50 › U6 › 266 · 1 h 11 min"): from leaving the first stop to arriving at the last one, live
    where known (`WidgetRouteRow.travelMinutes`). Station to station on purpose, not door to
    door, so it stays the time spent on the network even for routes with addresses. (55 is the
    Munich-first search, PR #40.)
57. **New launcher icon.** An amber clock above a teal route line on a dark navy gradient,
    matching the owner's Wattline app instead of the old blue "MVV" wordmark. The themed-icon
    layer is now its own drawable (`ic_launcher_monochrome`), because the colour foreground has
    gradients and overlapping shapes that would turn into one blob when tinted.
58. **Public repository.** The code is now public under GPL-3.0 (`LICENSE`), the README opens with
    the icon, badges and a feature list. Before publishing, real addresses in the recorded MVG
    test data were replaced with made-up ones throughout the history; the earlier history and
    its pull requests live on in a private copy.
59. **CI can be started by hand** (`workflow_dispatch`), from the Actions tab or
    `gh workflow run ci.yml`, e.g. to rerun main without a new commit.

60. **Planner changes between nearby stops with different names.** The route search used to
    change only at the same station, so Frankfurter Ring (U2) → Korbinianplatz (bus 50) had to be
    built by hand. `GtfsImporter.buildFootpaths` now links every pair of stations within 400 m
    (straight line at 1.1 m/s plus the 2-minute change buffer), and `ConnectionScanRouter` walks
    them between two rides. Journeys never start or end with a walk. Two router bugs found on
    the same commute are fixed too: a leg now starts where its trip was first boarded (Hbf →
    Gertrud-Grunow-Straße came out as U2 → 12 → 50 although the U2 meets the same bus 50 at
    Frankfurter Ring), and an option is dropped when a later departure arrives just as early
    (no more riding the U2 one stop the wrong way and back). Tests in `ConnectionScanRouterTest`
    and `GtfsImporterTest`.

61. **Screenshots in the README.** Three phone screenshots under `docs/screenshots/`: a saved
    route with live delays, the new-route form, and the fastest connections it found. Made with a
    demo route (Hauptbahnhof → Olympiazentrum) and cropped below the status bar.

## Known limitations (be aware of these)

- **No GTFS shape data**: the MVV feed's `shapes.txt` is empty, so line geometry comes from
  elsewhere, in order: MVG's route planner (encoded polylines, the same data the official app
  draws), OpenStreetMap relations via Overpass, OSRM for buses only, then straight hops. All are
  unofficial or community services; every failure falls through to the next option. See
  `ROADMAP.md` -> "Map geometry".
- **Live delay data is unofficial**: MVG's terms reserve the right to restrict automated access,
  and the endpoint has changed before. The in-app toggle lets you fall back to schedule-only data
  if it ever breaks.
- **Route planning is same-day only**, with a flat 2-minute minimum transfer buffer (no real
  transfer-time data exists in the feed to do better), and only considers transfers at the exact
  same station (no walking between nearby-but-different stops).
- **Tram badge color is an unverified guess** (falls back to the same orange used for buses) —
  no tram line appeared in any screenshot sampled so far.
- Some per-line colors (most U-Bahn/S-Bahn lines beyond what was directly screenshotted) use
  reasoned built-in defaults, not pixel-verified values.

## Database schema history

Versions 1-3 were development schemas, wiped and rebuilt on each bump (`station_lines`,
`line_colors`, then v4's `feed_meta.sourceLastModified`). From **version 4** on, saved routes are
kept across updates (v5 added `preferred_routes.pinned`): every schema change ships with a Room migration in `Migrations.kt`, guarded
by `MigrationsTest` (unit) and `MigrationTest` (instrumented). Only pre-v4 databases and
downgrades are still rebuilt. The how-to is in `ROADMAP.md` -> "Database".

## Build & install

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`. It's a debug build (unsigned, for
sideloading) — install it directly on an Android device with "install unknown apps" allowed for
whichever app you use to open the file.

Requires an Android SDK (`local.properties` → `sdk.dir`) with platform 37 and build-tools 36.0.0
installed, plus a JDK 17+.

## Test coverage

274 unit tests, all passing as of the last build, covering: GTFS CSV parsing edge cases (quoting,
CRLF, BOM, EOF handling), GTFS time parsing (including past-midnight `25:xx:xx` rollover), the
service-calendar exception logic, the route-estimation engine's leg-chaining and live-delay
re-routing, the Connection Scan Algorithm (direct/transfer/minimum-buffer/earliest-arrival cases),
the MVG live API client (against real captured JSON, not invented fixtures), the GTFS downloader's
conditional-update check and error handling (against a mock server), the intermediate-stop-sequence
and route_type resolution used for the map view, the OSRM road-routing and OpenStreetMap
relation clients (against a mock server), the route-geometry stitching/slicing math, transfer
distance/walk-time/slack math, line-color resolution, and reconciling a re-planned estimate
 against the connection a live notification is following.
UI correctness is also verified on a real device after each build; CI runs the instrumented
migration test on an emulator. Repository-level classes that wrap Room
DAOs are covered by `RepositoryDatabaseTest` on an in-memory Room database through Robolectric;
`EstimationRepository`'s live-data flow is the least tested part and is best checked on-device.
Compose UI tests (`AppUiTest`, `AppUiGermanTest`, `RouteListSwipeTest`) also run on Robolectric.

62. **Compact UI, like the owner's other apps.** `ui/theme/Compact.kt`: `CompactScale` scales the
    whole Compose tree (dp × 0.88, text × 0.77 via `LocalDensity`) and `compactTypography()` sets
    line height to 1.3 em instead of Material's fixed values. Same numbers as Homeping, Transcodr
    and Wattline, at the owner's wish (2026-12-13).

63. **Launcher icon on the Nightline v2 grid** (2026-12-22). Same clock over the same route, now in
    the grid all the owner's apps share: the clock sits in the 28-unit hero box (centre 54,42) with a
    navy halo drawn under it, the route in the line band with a 3-unit stroke.
    `ic_launcher_background.xml` is now the byte-identical copy every Nightline app uses (same
    colours as before), and `docs/icon.svg` shows the launcher crop.

64. **The look the owner's apps share** (2026-12-26). Colours, theme, top bar and settings page come from
    `Nightline.kt`. Settings opens from the top right; the bottom bar is gone, so the list has more room.
    `Look` keeps the light/dark choice (an earlier choice is moved over by `ThemePreferences.moveOldChoice`),
    `Lang` passes the language on to `AppLocale`.

65. **New README pictures** (2026-12-27). Drawn from the current app in phone and tablet size, with example
    routes between public stops; the old ones still showed the look before entry 64.
