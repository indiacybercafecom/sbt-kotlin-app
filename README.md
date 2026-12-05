# SBT — School & College Bus Tracker (Android)

Native Kotlin Android app for the SBT platform. It shares one Firebase project with the **SBT Main Admin Website**
(`sbt-admin-dashboard`): same Auth users, Firestore collections, Realtime Database nodes, Cloud Functions and rules.

| | |
|---|---|
| App name | **SBT** |
| applicationId | `com.schoolbustracker.icc` |
| Version | 1.0.0 (versionCode 1) |
| minSdk / target / compile | 26 / 35 / 35 |
| Firebase project | `school-bus-tracker-app-sanjay` (RTDB `https://school-bus-tracker-app-sanjay-default-rtdb.firebaseio.com`) |
| Callables region | `asia-south1` |

## Roles (no invented roles)

Stored `users.role` values follow `SHARED_CONTRACT_ANDROID.md`:

| Stored role | App experience |
|---|---|
| `school` (also accepts `department`) | **Department** dashboard (school or college, from `institution_type`) |
| `driver` | Driver dashboard |
| `student` | Student dashboard |
| `user` | Registration only → *Registration submitted — waiting for assignment* |
| `admin` | *Please use the SBT Admin Website* (no dashboard) |

Access is resolved in order: Auth session → live `users/{uid}` → `status` (active, else Access restricted) →
`approval_status` (pending → Pending screen, rejected → restricted) → role → `institution_id` with an active
`institutions/{id}` → dashboard. It re-runs on every user/institution document change and on resume, so a role,
suspension or institution change made on the website takes effect while the app is open. After approval the app
force-refreshes the ID token (`getIdToken(true)`) so the `{role, institution_id}` custom claims reach the RTDB rules;
the driver flow refreshes it again right before a trip starts.

## Features

**Common** — splash/session check, email + password login, Google sign-in (Credential Manager), registration with
institution picker (`listPublicInstitutions`, no role selector), forgot password, Pending / Access restricted /
Use website screens, change requested institution (`requestInstitution`), profile (edit own name/phone), DayNight
monochrome theme with manual override, offline banner, notification center (role-filtered), logout (clears Room
cache, removes this device's FCM token).

**Department** (`presentation/department`) — dashboard with live counts, buses online, SOS needing attention and
recent activity; students (search name/email/phone/ID, filters, profile, assign bus + route + pickup/drop stop in one
batch that writes `student_assignments/{studentUid}` and the user doc, remove assignment, activate/deactivate via the
`departmentSetUserStatus` callable only); drivers (assign to bus with previous-bus cleanup, live status, current
trip, last location, trip history); buses (CRUD, search/filter by status, assign driver, assign route, status,
delete with active-trip guard, live location, trip history); routes (CRUD, stops add/edit/delete/reorder with a map
stop picker, validation: ≥2 named, unique stops with valid coordinates; assign to bus; route map); live fleet map
(RTDB `bus_locations` query `orderByChild('institution_id').equalTo(inst)`, markers move in place); trips (active /
completed / cancelled, filter by date, bus, driver; trip detail with recorded or live path); pending registrations
(approve as driver/student via `departmentApproveUser`, reject via `departmentRejectUser`); send notification
(`sendInstitutionNotification`, students/drivers/one bus, templates for delay, route change, approaching stop);
SOS list with acknowledge/resolve (Firestore + RTDB status); More menu. Members cannot be created or renamed by the
Department — they join by approving registrations, and name/phone stay read-only (backend rules).

**Driver** (`presentation/driver`) — home (bus, route, status, today's trips, Start / Resume trip, SOS, last sync);
start trip after prominent location disclosure, foreground location permission, location-services check and
trip-type choice; duplicate prevention (server query of active trips for the bus + idempotent id
`${busId}_${yyyyMMddHHmm}` checked by `institution_id`+`trip_id` query); blocks when the server
`bus_assignments/{busId}` mirror doesn't name the driver; foreground service (type `location`, Fused Location
Provider 5 s / 10 m, rejects fixes worse than 30 m, heartbeat 30 s, speed/heading only when reported); active trip
screen with map and upload status (waiting for GPS / live / weak GPS / offline queued / denied / stopped); end trip
with confirmation (works offline: queued and re-validated by WorkManager); SOS with confirmation + optional message
(RTDB `sos_alerts`, queued if offline); history, notifications, profile.

**Student** (`presentation/student`) — home (institution, bus, registration, route, pickup/drop, driver, trip status,
last update, ETA) with a mini live map; live bus map (smooth marker, route polyline, live path, pickup/drop stops,
recenter, last updated, ETA/distance only when computable, otherwise "Estimate unavailable"); trip history with
offline cache, trip detail, notifications, profile. Only the assigned bus/route/trip are read.

## Architecture

MVVM + clean layers, XML views + Material 3, Navigation component (one graph per role), coroutines/Flow, Room,
WorkManager, manual DI (`di/AppContainer`).

```
app/src/main/java/com/schoolbustracker/icc/
├── data/        local (Room cache, trip points, pending ops), remote (Flow wrappers, RTDB tracking writer),
│                mappers (explicit field mapping), repositories (Firestore/RTDB/Functions), session (access resolution)
├── domain/      models, repository interfaces, logic (AccessResolver, LocationFilter, EtaCalculator, Validators,
│                TripIds, NotificationMerger, StopCodec), use cases (Start/End trip, Logout)
├── presentation/ auth, pending, common (RoleActivity shell, list/detail helpers), department, driver, student,
│                trips, notifications, profile
├── services/    LocationTrackingService (foreground, location)
├── maps/        map setup, dark style, marker icons, marker animation
├── notifications/ channels (trips, alerts, announcements, general + local tracking), FCM service, deep links, tokens
├── workers/     token sync, trip finalisation
└── utils/
```

Every `trips/buses/routes/users` query carries `where('institution_id','==',inst)`; Department RTDB list reads use
`orderByChild('institution_id').equalTo(inst)`; listeners stop when screens stop (`repeatOnLifecycle` +
`WhileSubscribed`).

## Firebase setup

1. `app/google-services.json` is committed (Firebase config is not a secret). It contains the
   `com.schoolbustracker.icc` Android client of project `school-bus-tracker-app-sanjay`.
2. Deploy the backend from `sbt-admin-dashboard` (Firestore rules, RTDB rules, indexes and Cloud Functions incl.
   `listPublicInstitutions`, `requestInstitution`, `departmentApproveUser`, `departmentRejectUser`,
   `departmentSetUserStatus`, `sendInstitutionNotification`, `onBusWritten`, `onSosCreated`, `onTripWritten`).
3. Buses created before `onBusWritten` was deployed need their driver assignment re-saved once so the
   `bus_assignments/{busId}` mirror exists (otherwise the driver sees "Live location isn't enabled for this bus").
4. Enable Email/Password and Google providers in Firebase Authentication.

### Register signing certificates (required for Google sign-in and a restricted Maps key)

Firebase Console → Project settings → *Your apps* → Android app **com.schoolbustracker.icc** → *Add fingerprint*:
add the release **SHA-1** and **SHA-256** (from `SHA.txt` in the signing-key package / `keytool -list -v`), plus
your debug keystore's SHA-1 for development. If you publish with Play App Signing, also add the *App signing key*
fingerprints from Play Console → Setup → App integrity. Then **download the new `google-services.json`** (it will
contain an Android OAuth client) and replace `app/google-services.json`.

## Google Maps key

The Maps key is resolved at build time in this order: `MAPS_API_KEY` in `local.properties` → `MAPS_API_KEY`
environment variable → the `current_key` of the `com.schoolbustracker.icc` client in `app/google-services.json`.
Enable **Maps SDK for Android** for that key in Google Cloud Console, and restrict it: *Application restrictions →
Android apps → package `com.schoolbustracker.icc` + release SHA-1 (and debug SHA-1)*; *API restrictions →* Maps SDK
for Android (plus the Firebase APIs if you reuse the Firebase key). Without a key the map screens show a clear
"map isn't configured" state instead of crashing.

## Build

Requirements: JDK 17, Android SDK 35. The Gradle wrapper (8.11.1) is included.

```bash
./gradlew :app:testDebugUnitTest          # JVM unit tests
./gradlew :app:assembleDebug              # debug APK
./gradlew :app:assembleRelease :app:bundleRelease   # signed release APK + AAB (needs signing config)
```

### Signing

Release signing reads `keystore.properties` in the project root (gitignored):

```
storeFile=keystore/sbt-release.jks
storePassword=…
keyAlias=sbt
keyPassword=…
```

or the environment variables `SBT_KEYSTORE_FILE`, `SBT_KEYSTORE_PASSWORD`, `SBT_KEY_ALIAS`, `SBT_KEY_PASSWORD`.
Without either, release builds are produced unsigned. Never commit the keystore or its passwords; keep a secure
backup — losing it means you can't update the app (unless Play App Signing holds the app key).

Verify: `apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk` and
`jarsigner -verify app/build/outputs/bundle/release/app-release.aab`.

Signed artifacts for 1.0.0 are in `release/1.0.0/`.

## Testing

See [`docs/TESTING.md`](docs/TESTING.md) for what was executed and what still needs devices / a live backend.
CI (`.github/workflows/android.yml`) runs the unit tests and a debug build on every push to `main` (no secrets).
