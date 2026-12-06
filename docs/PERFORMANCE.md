# SBT Android — performance audit (v1.0.1)

Scope: Firebase listeners, Flow collection, RecyclerView updates, main-thread work, Room caching and the driver
tracking service. Every finding below was checked in the 1.0.0 source (`c3be7a5`). Only real problems were changed,
and GPS accuracy was not lowered (`PRIORITY_HIGH_ACCURACY`, 5 s interval, 30 m accuracy cut-off, 10 m / 30 s
upload rules are all unchanged).

Numbers come from JVM unit tests in `app/src/test/java/com/schoolbustracker/icc/perf/`, run with
`./gradlew :app:testDebugUnitTest`. Each run also writes its lines to `app/build/perf/results.txt`. They count
work (listener attachments, rows re-bound, views inflated, uploads). Timings are JVM microbenchmarks on the build
machine (aarch64, 2 vCPU, JDK 17), so they compare before and after on the same machine and are not device
timings. No device or emulator was available, so nothing here was profiled on a phone.

## Results

| # | Area | Metric | Before (1.0.0) | After (1.0.1) | Test |
|---|---|---|---|---|---|
| 1 | Student / driver assignment flows | Route-listener attachments for 120 bus-document updates (1 real route change) | **120** | **2** | `RouteListenerChurnTest` |
| 1 | same | Bus update → assignment emitted (in-memory listener, 3,000 samples after 500 warm-up) | p50 40.8 µs · p95 120.3 µs · 3,500 attachments | p50 9.3 µs · p95 14.3 µs · 1 attachment | `RouteListenerChurnTest` |
| 2 | Driver tracking service, bus waiting 5 min at a stop (12-min trip model) | Longest gap between location uploads | **305 s** | **30 s** | `StationaryHeartbeatTest` |
| 2 | same | Seconds the bus showed as *stale* to students / department (2-min rule) | **184 s** | **0 s** | `StationaryHeartbeatTest` |
| 2 | same | Fixes delivered → uploads | 85 → 85 | 145 → 95 | `StationaryHeartbeatTest` |
| 3 | Department dashboard tiles, 600 live ticks | Tiles re-bound | **4,800** | **12** | `ListDiffTest` |
| 3 | same | DiffUtil cost per tick (8 tiles) | — (no diff) | p50 11.7 µs · p95 16.3 µs | `ListDiffTest` |
| 4 | Route editor, 30 stops | Rows touched by "move up" / editing one stop | 30 / 30 | 3 (1 move + 2 renumbers) / 2 | `ListDiffTest` |
| 5 | Bus detail during a live trip, 60 location ticks (5 min) | Field rows + buttons inflated | **1,020** | **458** | `DetailRenderTest` |

Notes:
- **1:** the timing in row 1 measures the operator only. In the app, each avoided attachment is also a Firestore
  listen (a network round trip and a billed document read). That cost isn't in the microbenchmark, so the attachment
  count is the number that matters.
- **2:** this is a model. Fixes come every 5 s with ±2 m jitter and 8 m accuracy, and the Fused provider's
  `setMinUpdateDistanceMeters` gate holds back fixes closer than the gate to the last delivered one, as documented.
  The real `LocationFilter` then decides uploads exactly as `LocationTrackingService` does. The extra uploads after
  the fix are the 30 s heartbeat while the bus waits.
- **5:** the speed row changes on most ticks while the bus moves, so field rows still re-render then. The 8 action
  buttons are now built once instead of 60 times.

## Findings and fixes

| Finding | Evidence (1.0.0) | Fix (1.0.1) |
|---|---|---|
| **Route listener re-attached on every bus update** | `StudentViewModel.view`: `observeBus(busId).flatMapLatest { observeRoute(rid) }`. `DriverViewModel.assignment`: `…distinctUntilChanged().flatMapLatest { observeRoute(bus.routeId) }`. Any change to the bus document (status, driver, `updated_at`) cancelled the route listener and attached a new one. | New `utils/FlowOperators.kt` `combineLatestByKey`. The route listener is only re-subscribed when the route id changes. A route is never paired with a bus that has a different route id, and errors still propagate. Used in both view models. |
| **Stationary bus goes stale** | `LocationTrackingService`: `LocationRequest…setMinUpdateDistanceMeters(10f)`. While the bus stood still the provider delivered no fixes, so `LocationFilter`'s 30 s heartbeat never ran. After 2 min the bus showed as stale or offline at every long stop. | `LocationFilter.MIN_UPDATE_DISTANCE_M = 0f`. The provider delivers every 5 s fix and `LocationFilter` still drops moves under 10 m, except the 30 s heartbeat. Priority, interval and accuracy are unchanged. |
| **Duplicate `.info/connected` listener in the service** | `startUpdates()` launched a new `observeConnected()` collector each time it ran, with no handle to cancel it. A restart within the same service instance added another listener. | The collector is kept in `connectedJob`. It is cancelled before a new one starts, in `stopTracking()` and in `onDestroy()`. |
| **`notifyDataSetChanged` on live screens** | `StatAdapter.items` setter called `notifyDataSetChanged()` on every dashboard emission: every RTDB location write for every bus re-bound all 8 tiles. `RouteEditFragment.StopsAdapter` did the same on every edit. | Both are `ListAdapter`s with `DiffUtil.ItemCallback`s (`StatAdapter.DIFF`, `STOP_DIFF`). Lint's `NotifyDataSetChanged` warning is gone. |
| **Detail screens re-inflated every tick** | `DetailScreen.fields()` / `actions()` called `removeAllViews()` and re-inflated on every emission. `BusDetailFragment` and `StudentHomeFragment` re-render on each bus-location write. | `utils/RenderMemo`: fields are re-inflated only when their text changes. `actions(key = …)` rebuilds the buttons only when what they depend on changes. Callers that pass no key keep the old behaviour. |
| **Marker bitmaps allocated per update** | `MapSupport.busIcon()` drew a new 40 dp bitmap and descriptor on every `setIcon` call (every location update on 5 screens). | The icons are cached per kind, stale flag, theme and density. |
| **Snapshot mapping on the main thread** | Firestore and RTDB deliver callbacks on the main thread, and `.map { documents.map(::toX).sorted… }` ran there. For example, up to 300 trips per status for the department. | `.flowOn(Dispatchers.Default)` on the list queries: buses, routes, members, pending registrations, trips by status / bus / driver, institution bus locations and driver status. Listeners still attach and detach with the collector. |
| **Tickers running in the background** | `ActiveTripFragment`, `StudentHomeFragment` and `LiveBusFragment` ran `while (isActive) { delay(30_000) … }` in `viewLifecycleOwner.lifecycleScope` without `repeatOnLifecycle`, so they kept re-rendering while stopped. | Wrapped in `repeatOnLifecycle(STARTED)`. |
| **Map loading never finished** | See README → Maps. `MapSupport.attach` waited only for `onMapLoaded`, which never fires when tiles are not authorised. | `MapHost` handles loading, slow (8 s) and timeout (20 s) states with a classified error and Retry. It is cleaned up in `onDestroyView`. |

## Checked and left as is (no problem found)

- **Firebase listener lifetime:** `snapshots()` and `values()` are `callbackFlow`s that remove the listener in
  `awaitClose`. Every screen collects through `collectWhileStarted` (`repeatOnLifecycle(STARTED)`). View-model flows
  use `stateIn(WhileSubscribed(5_000))`. The department data is one activity-scoped `DepartmentData`, so each
  query has a single listener shared by all screens.
- **StateFlow equality:** `stateIn` already de-duplicates equal values (data classes). Key-derived flows use
  `distinctUntilChanged()` before `flatMapLatest` (bus key, trip id, active bus id). No extra operators are needed.
- **Generic lists:** `RowAdapter` was already a `ListAdapter` with DiffUtil, and `AsyncListDiffer` diffs off the
  main thread.
- **Room:** DAOs are `suspend` or `Flow` (no `allowMainThreadQueries`). Trip points are inserted on
  `Dispatchers.IO`. The offline caches for assignment, student view and trips are written via suspend DAOs.
- **Driver GPS:** `PRIORITY_HIGH_ACCURACY`, 5 s interval, 2.5 s fastest, fixes worse than 30 m rejected, upload on
  ≥ 10 m or 30 s heartbeat, path sampling every 30 s / 50 m. The only change is the provider-side distance gate
  described above.
- **Department `bus_locations`:** one query, `orderByChild('institution_id').equalTo(inst)`, markers moved in
  place (`MarkerAnimator`), and no redraw per update.

## Not measured here

Frame timing, jank, memory and battery need a device (Android Studio profiler, `adb shell dumpsys gfxinfo`,
Battery Historian). Firestore read counts in production can be checked in Firebase console → Usage.
