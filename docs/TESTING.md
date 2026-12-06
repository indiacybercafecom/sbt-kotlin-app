# SBT Android — testing record

## v1.0.1 (versionCode 2)

Only what was actually run is marked **Executed**. Environment: the same Linux aarch64 container (JDK 17, Gradle 8.11.1,
AGP 8.7.3, SDK 35 / build-tools 35.0.0). There was still no emulator, device or test Firebase account.

### Executed
- **JVM unit tests:** `./gradlew :app:testDebugUnitTest` → **60 tests, 0 failures, 0 errors, 0 skipped** (47 from
  1.0.0 + 13 new):

| New suite | Tests | What it covers |
|---|---|---|
| `MapLoadPolicyTest` | 3 | Map failure classification (offline / tiles not authorised / init failed), slow-before-timeout timings, stop-name suggestion from a geocoded address (place name over a house number → street → area → city) |
| `perf.RouteListenerChurnTest` | 4 | `combineLatestByKey`: route listener attaches 2× instead of 120× for 120 bus updates; per-update p50/p95; never pairs a route with a bus of another route id; inner errors propagate |
| `perf.StationaryHeartbeatTest` | 2 | Stationary-stop model: max upload gap 305 s → 30 s, stale time 184 s → 0 s; GPS priority / interval / accuracy constants unchanged |
| `perf.ListDiffTest` | 2 | Real `StatAdapter.DIFF` / route-editor ItemCallback: 4,800 → 12 tile re-binds over 600 ticks; reorder = 1 move + 2 renumbers |
| `perf.DetailRenderTest` | 2 | `RenderMemo`: bus detail inflations over 60 location ticks 1,020 → 458; memo semantics |

  Numbers and method: `docs/PERFORMANCE.md`.
- **Lint:** `./gradlew :app:lintDebug` → **0 errors, 45 warnings** on the first complete run (CredentialManagerSignInWithGoogle 1,
  LabelFor 7, MergeRootFrame 1, ObsoleteSdkInt 2, Overdraw 6, PluralsCandidate 5, SetTextI18n 5, UnusedResources 18).
  The one new Overdraw (stop picker root background) and the one new unused string (`use_this_location`) were then removed;
  `NotifyDataSetChanged` (1.0.0) is gone. Two earlier lint attempts were killed by the container (Gradle daemon disappeared
  under memory pressure from other processes); the third run with `-Xmx2g` completed.
- **Release build:** `:app:assembleRelease :app:bundleRelease` (R8 + resource shrinking, signed with the release key) →
  BUILD SUCCESSFUL in 5m 6s (rebuilt after the two lint clean-ups). `release/1.0.1/SBT-v1.0.1-release.apk` is
  4,751,794 bytes (SHA-256 `8cf22a75eb3521867cc0e09e79ae44b932fdf2a3bd8d3017bee8c4cfced397d3`).
  `release/1.0.1/SBT-v1.0.1-release.aab` is 7,537,244 bytes (SHA-256
  `ed0599822f2e0014e757bd999c493602b1c4691707e6542e83e1b24bfaf39f60`).
- **APK checks:**
  - `aapt2 dump badging`: package `com.schoolbustracker.icc`, versionCode 2, versionName 1.0.1, label `SBT`, minSdk 26,
    targetSdk 35.
  - `apksigner verify --print-certs`: **Verifies** (v2), signer `CN=SBT, O=India Cyber Cafe, C=IN`, SHA-1
    `7d7f839242a743127fcbaed9da75675e30052bbf`. This is the same key as 1.0.0, so the app updates in place.
- **AAB check:** `jarsigner -verify` → **jar verified**, `CN=SBT, O=India Cyber Cafe, C=IN`.
- **R8 mapping:** `StopPickerFragment` (named in the nav graph) and `SupportMapFragment` keep their class names.

### Not executed in 1.0.1 (needs a device and a working Maps key)
| Area | How to verify |
|---|---|
| Map states on device | With the current key (Maps SDK not enabled / no billing): open any map → "Loading map…" → "Still loading the map…" at 8 s → "Map tiles didn't load" with Retry at 20 s; logcat `SBT-Maps` shows `onMapReady` and the timeout. In airplane mode: "You're offline", and it reloads when you reconnect. After enabling Maps SDK + billing: the overlay disappears on `onMapLoaded`. Rotate and leave the screen while loading: no crash, no late callbacks. |
| Stop picker | Route → Add stop: search a place (results list, one result jumps directly), "no results", and a device without a Geocoder; Tap-to-place (tap moves pin + camera; long-press drags the pin); Move-map (centre pin, address refreshes when the camera stops); My location: first ask → rationale → deny → "Don't ask again" → Settings snackbar; location services off → "Turn on"; sheet collapse / expand; empty name → sheet expands with an error; Confirm writes name / latitude / longitude / order exactly as before (check the website). Light and dark theme. |
| Stationary heartbeat | Drive test: stop for 3+ minutes → the department and student maps keep "Live", and `bus_locations.last_update` advances about every 30 s. |
| Everything listed for 1.0.0 below | Same as before. |

---

## v1.0.0 (versionCode 1)

Only what was actually run is marked **Executed**. Everything else is listed honestly as **Not executed** with the
reason; nothing below is claimed to have passed unless it ran.

Environment: Linux aarch64 build container, JDK 17 (Temurin), Gradle 8.11.1, AGP 8.7.3, Kotlin 2.0.21,
Android SDK 35 / build-tools 35.0.0. No emulator or physical device was available, and no test Firebase accounts.

## Executed

### JVM unit tests — `./gradlew :app:testDebugUnitTest` → **47 tests, 0 failures, 0 errors**

| Suite | Tests | What it covers |
|---|---|---|
| `AccessResolverTest` | 12 | school/department → Department, driver, student granted; `user` and pending → Pending; admin → Use website; suspended/inactive first; rejected; unknown/missing role → safe error; missing / inactive institution → restricted; waits while institution loads |
| `LocationFilterTest` | 9 | accept first fix; reject accuracy > 30 m / unknown; configurable threshold; invalid coordinates; skip < 10 m until 30 s heartbeat; out-of-order fixes; speed only when reported; path sampling 30 s / 50 m; path down-sampling |
| `EtaCalculatorTest` | 5 | remaining distance along the route polyline and ETA; no ETA without a reliable speed (distance still shown); unavailable when stale / no fix / off route / stop passed / unknown stop / < 2 stops; case-insensitive stop names; minimum 1 min |
| `ValidatorsTest` | 6 | email, password, phone, capacity, registration, name, route (≥2 stops, valid coords, unique and non-blank names), notification length |
| `TripIdsTest` | 4 | `${busId}_${yyyyMMddHHmm}` format, same minute → same id (idempotent retry), unsafe characters, suffix variant |
| `NotificationMergerTest` | 3 | merge + de-duplicate + newest first; role filter (students don't see driver-only records, direct `user_ids` always shown); `school`/`department` alias |
| `StopCodecTest` | 3 | round trip, separators/backslashes in names, corrupt input |
| `StartTripUseCaseTest` | 5 | (fakes for TripRepository, TripSessionStore, TrackingWriter) start creates the contract trip and publishes RTDB state; blocked without bus / route / active bus / institution; another driver's active trip blocks a duplicate; own active trip is resumed (no new doc); interrupted attempt reuses its id; taken id gets a suffix |

### Builds
- `:app:compileDebugKotlin` — BUILD SUCCESSFUL.
- `:app:assembleRelease :app:bundleRelease` (R8 minify + resource shrinking, signed with the release key) —
  BUILD SUCCESSFUL in 6m 38s. APK 4,721,326 bytes, AAB 7,500,055 bytes (`release/1.0.0/`).
- `aapt2 dump badging` on the APK: package `com.schoolbustracker.icc`, versionCode 1, versionName 1.0.0,
  label `SBT`, targetSdk 35.
- `apksigner verify --print-certs` (APK): **Verifies** (v2 scheme; minSdk 26 needs no v1), signer
  `CN=SBT, O=India Cyber Cafe, C=IN`, SHA-1 `7d7f839242a743127fcbaed9da75675e30052bbf`,
  SHA-256 `948b8a75755393ca6d2d96dfbee4d08621fabf277d20457c31391d15f52bab3a`.
- `jarsigner -verify` (AAB): **jar verified**, signed by `CN=SBT, O=India Cyber Cafe, C=IN`.
- R8 mapping checked: navigation fragments and WorkManager workers are kept.
- `:app:lintDebug` — first run: 1 error (NewApi: `android:windowLightNavigationBar` needs API 27 with minSdk 26),
  fixed with `tools:targetApi="27"` (the attribute is simply ignored on API 26; compiled resources are unchanged).
  Re-run: **0 errors, 46 warnings** (UnusedResources 17, LabelFor 7, SetTextI18n 7, Overdraw 5, PluralsCandidate 5,
  ObsoleteSdkInt 2, NotifyDataSetChanged 1, MergeRootFrame 1, CredentialManagerSignInWithGoogle 1 — a false positive,
  `GoogleIdTokenCredential.createFrom` is used).

## Not executed (needs devices, accounts or the live backend)

| Area | Why not run here | How to run |
|---|---|---|
| Instrumented / UI tests (Espresso) | No emulator or device in the build environment | Run on Android 10–15 devices/emulators |
| Email/password + Google login, registration, forgot password | Needs network access to Firebase Auth from a device and test accounts; Google sign-in also needs the release/debug SHA-1 registered (see README) | Manual QA checklist below |
| Role routing incl. live role / status / institution change from the website | Needs two clients on the live project | Change role/status on the website while the app is open |
| Department CRUD (buses, routes, stops, assignments), approvals, notifications, SOS acknowledge/resolve | Needs a Department account and deployed rules/functions | Manual QA; confirm records on the website |
| Driver trip: foreground service, background/locked-screen tracking, offline queueing, end trip, SOS | Needs a real device with GPS and Play services | Drive test; toggle airplane mode mid-trip |
| Student live map, ETA, notifications | Needs an active trip from a driver device | Two devices |
| Firestore / RTDB security rules | Rules live in `sbt-admin-dashboard`; emulator tests belong to that repo | `firebase emulators:exec` there |
| FCM delivery, channels, deep links | Needs deployed functions + device tokens | Trigger trip start/complete, SOS, announcements |
| Font scaling, dark mode, small screens | No device | Manual QA |

### Manual QA checklist (for the first device run)
1. Fresh install → Create account → pick institution → *Registration submitted*; check `users/{uid}` (`role:user`, `approval_status:pending`).
2. Department approves as student → student app switches to Student dashboard without re-login.
3. Department: add bus, add route with ≥2 stops via the map picker, assign route to bus, approve a driver, assign driver to bus, assign student (bus + pickup) → verify on the website.
4. Driver: Start trip → disclosure → permissions → trip type → tracking notification → lock screen 5 min → Department live map and student map move; end trip → completed everywhere, `active_trips` removed, `bus_locations.is_active=false`.
5. Airplane mode during a trip → "Offline · updates will send…"; end trip offline → "Trip ended offline"; reconnect → trip completed on the server.
6. SOS from driver → Department SOS list + website; acknowledge, resolve with note.
7. Website: suspend the student → app shows Access restricted immediately; deactivate institution → restricted.
8. Admin account login → "Please use the SBT Admin Website".
