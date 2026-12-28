# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

DrinkWater is a Kotlin Multiplatform app for motivating yourself and your friends to drink water: accounts,
friends, logging drinks, stats, nudges and notifications. Four Gradle modules: `server` (Ktor, JVM),
`shared` (KMP: API models and HTTP client, used by both server and app), `composeApp` (Compose
Multiplatform UI for Android, iOS and the web via Kotlin/Wasm; an Android library, not an app) and `androidApp` (the
Android app around it: `MainActivity` and the Android-only pieces, its own module because AGP 9 doesn't support
`com.android.application` next to the multiplatform plugin). `iosApp` is the Xcode entry point; iPhone
users without a paid Apple account use the web app, which the server itself serves. README.md is the short guide to setting up a
server; `docs/` has the rest: `hosting.md` (running the server, admin panel), `push-notifications.md`, `android.md`
(releases, signing, invite links) and `development.md` (endpoint table, environment variables, device setup). Keep
README.md short and put details in `docs/`.

## Commands

```
./gradlew :server:run                         # server on :8080 (dev mode, SQLite file drinkwater.db in server/)
./gradlew :server:test                        # server tests (in-process server + real shared client)
./gradlew :server:test --tests 'ApiTest'      # one class; add a method name for one test:
./gradlew :server:test --tests 'ApiTest.changing the password logs out other devices'
./gradlew :composeApp:testAndroidHostTest     # app unit tests (commonTest, run on the JVM)
./gradlew :androidApp:assembleDebug :androidApp:assembleRelease
./gradlew :composeApp:wasmJsBrowserDistribution  # web app; :server:run then serves it at /
./gradlew :composeApp:wasmJsBrowserDevelopmentRun # web dev server on :8081, proxies the API to :8080
./gradlew :server:run --args="reset-password <username>"   # maintenance command, see Commands.kt
```

CI (`.github/workflows/build.yml`) runs exactly the server tests, app tests, debug + release APK builds, the web
build and the server image build (published from `main` as `:main`). Releases are `.github/workflows/release.yml`:
a `v1.2.3` tag (a release published on GitHub) runs the tests, builds the APK signed with the keystore from repository
secrets, attaches it to the release and publishes the image as `:1.2.3`, `:1.2` and `:latest` (`docs/android.md`).
Dependabot (`.github/dependabot.yml`) opens weekly update pull requests; it can't run Gradle, so
`dependabot-yarn-lock.yml` regenerates `kotlin-js-store/wasm/yarn.lock` on them (Gradle in a read-only job, the commit
in a job without Gradle) and starts `build.yml` on that commit with `workflow_dispatch`. When changing dependencies by
hand, run `./gradlew kotlinWasmUpgradeYarnLock` from a clean `build/wasm` (CI installs from scratch and prunes what an
incremental install keeps). Build release too when touching Android dependencies: `lintVitalRelease` only runs there (it once caught an old
Fragment version pulled in by Firebase). iOS can only be built on macOS via Xcode; its Kotlin code in
`iosMain` can't be compiled on Linux, so keep it small and say when it is unverified.

Server config comes from env vars: `JWT_SECRET` (required outside dev mode), `DATABASE_URL`,
`FCM_SERVICE_ACCOUNT_FILE` (Android push is off without it or when the file isn't there or isn't a key; the image
sets it to `/run/firebase/service-account.json`, where compose.yaml mounts the `firebase/` folder next to itself, so that
an older image never sees a path it can't cope with; the log says which push is on), `WEB_PUSH_SUBJECT` and `WEB_PUSH_KEYS_FILE` (web push,
off without the subject), `TRUSTED_CLIENT_IP_HEADER` (rate limiting behind a proxy),
`WEB_APP_DIR` (defaults to the web build in this checkout,
if any), `ADMIN_TAILSCALE_USERS`, `ADMIN_PORT`, `ADMIN_HOST` and `FEEDBACK_GITHUB_REPO` (admin panel, off unless the first is set) and
`DRINKWATER_VERSION` (what `GET /version` reports and the apps show via `versionText`; the image gets it as a build
argument from CI, the release version or `main (<short sha>)`, default `dev`), and `ANDROID_APP_CERT_SHA256` /
`ANDROID_APP_PACKAGE` (`/.well-known/assetlinks.json`, which lets the Android app open invite links; 404 without a
fingerprint). `release.yml` reads the signing key's fingerprint with `keytool` and builds it into the release image as
`BUILT_IN_ANDROID_APP_CERT_SHA256`, which the server uses when `ANDROID_APP_CERT_SHA256` is empty (compose.yaml always
passes the latter on, so the image's needs a name of its own).
The app picks up `androidApp/google-services.json` only if
the file exists; `release.yml` writes it from the optional `GOOGLE_SERVICES_JSON` secret.

Deployment (`docs/hosting.md`): CI builds the `Dockerfile` on every run and publishes it to
`ghcr.io/<owner>/drinkwater` (amd64 + arm64): `:main` and `:sha-<commit>` from `main`, `:latest` only from releases,
which is what the Docker host runs. The image only copies
`server/build/install/server` and the web build, so Gradle builds those first, outside Docker, because configuring
the project needs the Android SDK; with no `RUN` steps, arm64 needs no emulation. On the Docker host, `setup.sh`
(run with `curl | bash`) installs Docker, writes `~/drinkwater/{compose.yaml,.env,update.sh}` and optionally a
systemd timer that runs `update.sh` (`docker compose pull` + `up --wait`) every five minutes. `compose.yaml` runs the
image, with the app on the host's 127.0.0.1:8080; the way in is either the Cloudflare Tunnel service (the `cloudflare`
Compose profile, `COMPOSE_PROFILES` in `.env`) or Tailscale Funnel on the host (`tailscale funnel --bg 8080`), chosen
in `setup.sh` and stored as `DRINKWATER_ACCESS`, and `TRUSTED_CLIENT_IP_HEADER` must match it (`CF-Connecting-IP` or
`X-Forwarded-For`, which Funnel overwrites). Host-specific additions go in `compose.override.yaml`, which `setup.sh`
never touches.
The server and `shared` target Java 21 because the image runs a Java 21 JRE. It must stay one container (SQLite file,
WebSocket sessions and rate limits in memory). The image's `HEALTHCHECK` curls `/health` (`routes/HealthRoutes.kt`,
which also queries the database), which `up --wait` waits for.

## Architecture

**Shared contract.** Every request/response type is a `@Serializable` class in `shared/.../api/`, and
`shared/.../client/DrinkWaterApi.kt` is the one client for the whole API. When adding an endpoint, add the DTO
there, the route on the server, and a method on `DrinkWaterApi`; the app only talks to the server through it.
`Notification` is a sealed interface with `@SerialName` discriminators, sent as JSON over the WebSocket and
summarized for push via `describe()`.

**Server layering.** `Application.module(config, push)` wires everything by hand (no DI): `DatabaseFactory`
→ `Db` → services → routes. Routes (`routes/`) are thin; logic and validation live in `services/`, which throw
`ApiException(status, message)` that StatusPages turns into `ErrorResponse`. All DB access goes through
`Db.query { }` (Exposed 1.x DSL in a `JdbcTransaction`, runs on Dispatchers.IO; files import
`org.jetbrains.exposed.v1.core.*` for tables and operators and `org.jetbrains.exposed.v1.jdbc.*` for queries and statements). Packages are top-level (`routes`, `services`, `database`,
`auth`, `push`, `config`), not under `org.erbeenjoyers.drinkwater`.

- **Schema changes:** tables are in `database/Tables.kt`. There are no migrations; on startup
  `addMissingColumns` adds new columns to existing databases, so a new column must be nullable or have a default.
  Anything beyond adding columns needs a hand-written migration.
- **Auth:** JWT (`auth/JwtService.kt`) with the user id as subject and a `ver` claim. `Users.tokenVersion` goes up
  on every password change and the `jwt { validate }` block in `Application.kt` rejects tokens whose version
  doesn't match, which also rejects tokens of deleted users. Routes inside `authenticate { }` read the user via
  `call.userId`. Tokens last 30 days, but the app swaps its token through `/auth/refresh` at most once a day while it
  is used (`refreshTokenIfDue`), so only an unused device is logged out. A password change and `/me/logout-others`
  raise the version, forget the user's other devices' push registrations (all but `keepDevice`) and close their
  WebSockets (`endOtherSessions` in `AuthRoutes.kt`).
- **Status codes the app depends on:** the app treats any 401 as an expired session and logs the user out, so a
  wrong password while logged in (change password, delete account) is 403, not 401.
- **Notifications:** `NotificationService` sends to a user's open `/notifications` WebSockets (several devices
  per user) and pushes to their registered devices that don't have one open and want that kind
  (`Notification.kind`, `NotificationChoices`, chosen per device in the reminders dialog and sent with
  `registerDevice`): each app makes a random `deviceId` (`DeviceIdStore`), registers with it and connects with
  `?device=`; a device registered without one (older apps) is only pushed to while no connection is open. The pushes
  go through `PushSender` in the background scope:
  `PlatformPushSender` sends `WEB` devices (token = the browser's subscription JSON) through `WebPushSender` and the
  rest through `FcmPushSender`, each `NoPush` when unconfigured. `ReminderService` runs a loop in the application
scope that each minute pushes the reminders of devices that registered reminder settings (the web app's),
computing due times with the shared `nextReminder` (`shared/.../reminders/`), the same function Android schedules with;
it stores nothing about sent reminders, it checks whether one fell between the previous check and now.
`WeeklySummaryService` works the same way for the summary of the week, pushed on Sunday at 19:00 in each device's time
zone to devices that registered with `weeklySummary` (all platforms with push send it, with their time zone). Web subscriptions must point at a known push service
  (`WebPushSubscription.parse`), or the server could be made to post anywhere. A friend's drink carries its `logId`, and `POST /friends/{id}/drinks/{logId}/cheers` sends them `Notification.Cheers`
  (the Cheers button in the feed and on the live message; once per drink and friend, within `CHEERS_WINDOW_MS`, and
  under the nudges switch). The Android app registers with `appShowsPush`, so `FcmPushSender.fcmRequest` sends its pushes as
  FCM data (`PushData` keys, high priority) instead of a notification Firebase shows: `PushService` in
  `androidApp/.../PushNotifications.kt` shows them, with a Cheers action on a friend's drink that `CheersReceiver`
  sends through the app's session (`appApi`, shared with the widget). Older APKs still get notification pushes. Nudge rate limiting, the record of who cheered what, and the cooldown on friend request notifications (so a stranger can't send, cancel and resend to flood someone), are in memory in `FriendService` (`PairCooldown`).
- **Invites:** `Users.inviteCode` (128 random bits, base64url, made on first `GET /me/invite`, replaced by
  `/me/invite/reset`); `FriendService.acceptInvite` makes the two friends with no request, accepting one that is pending
  either way, and notifies the inviter (`Notification.InviteAccepted`). The link is `https://<server>/invite#<code>`
  (`inviteLink`, `INVITE_PATH`): the fragment never reaches the server, which answers `/invite` with the web app.
  `inviteCodeFromLink` reads it (and the older `/#invite=<code>`) in the web app's `main.kt`, which removes it from the
  address bar, and in `MainActivity`, which Android opens for links to the release server's `/invite` (App Links:
  `autoVerify` intent filter with the host from `drinkwater.releaseServerUrl`, `singleTask` + `onNewIntent` for a
  running app, verified against `assetlinks.json`). `App` hands it to `AppViewModel.openInvite`, which accepts it once
  someone is logged in. The invite dialog draws the QR code with qrose.
- **Time zones:** stats, streaks and the leaderboard are computed per request in the caller's IANA zone (`tz`
  parameter / `timeZone` field, default UTC), see `services/Stats.kt`. `/me/stats?days=` returns up to 366 daily
  totals for the stats screen's history chart, which `History.kt` turns into bars (a year as monthly averages).
- **Web app:** `routes/WebAppRoutes.kt` serves the built web app at `/` (the API routes are more specific and win).
  Browsers can't set headers on a WebSocket, so `/notifications` also accepts the token as the subprotocols
  `drinkwater, <token>` (`NOTIFICATIONS_PROTOCOL`, read by `authHeader` in `Application.kt`).
- **Admin panel:** `admin/AdminPanel.kt` is a second Ktor server on `ADMIN_HOST:ADMIN_PORT` (127.0.0.1:8090), started
  from `Application.module` only when `ADMIN_TAILSCALE_USERS` is set. It trusts `tailscale serve` for identity
  (`Tailscale-User-Login`, which serve strips from incoming requests), refuses Funnel traffic
  (`Tailscale-Funnel-Request`) and POSTs without `Sec-Fetch-Site: same-origin`. Queries live in
  `services/AdminService.kt`; changes reuse `UserService`. Its Feedback page lists what users sent with the account
  menu's Suggest an idea (`POST /me/feedback`, `FeedbackService`, table `Feedback`, deleted with the account; at most
  `MAX_FEEDBACK_PER_DAY` a day, counted in the database), with the app's `platform` and `appVersion`, which `App` gets
  from each entry point. Its Create issue link (`githubIssueUrl`) opens a filled-in GitHub issue, without the sender's
  name, in `AdminConfig.issueRepository`: `FEEDBACK_GITHUB_REPO`, else `BUILT_IN_FEEDBACK_GITHUB_REPO`, which CI builds
  into the image from `github.repository` (the same trick as the Android fingerprint). In Docker it listens on 0.0.0.0 and `compose.yaml`
  publishes it on the VM's 127.0.0.1 only; the Cloudflare tunnel must never point at it (`docs/hosting.md`, "Admin panel").
- **Commands:** `main(args)` runs a maintenance command from `Commands.kt` instead of the server when given
  arguments. They work on the database directly and can run while the server is up.

**Server tests** (`server/src/test`) start the real module with `testApplication` against a temp SQLite file
(`apiTest { client -> }` in `ApiTest.kt`) and mostly drive it through `DrinkWaterApi("http://localhost", client)`,
so they cover the shared client too. `RecordingPush` captures pushes. bcrypt (cost 12) makes each
register/login take ~0.25 s.

**App.** `App.kt` builds a single `AppViewModel` (one big view model holding `auth`, `home`, `stats`, `friends`,
`feed`, `account` state as Compose `mutableStateOf`); screens in `ui/` are stateless and get state + callbacks.
Coroutines for the logged-in user run under `sessionJob` (`launchInSession`) so logging out cancels them all.
Every view model coroutine starts through `launchSafely`, whose handler prints the whole error and shows "Something
went wrong" instead of letting it reach the platform's last resort, which on the web stops Compose (a white page).
Code catches `Exception` for expected failures; the shared client turns transport failures that aren't one (a browser's
failed fetch is a `kotlin.Error`) into `ServerUnreachable`, so those are caught too.
Snackbar messages are `Message`s, which can carry a button; a logged drink's has Undo. `MainScreen`'s `MessageHost` shows
them at the top, under the greeting, on the theme's surface: at the bottom they covered the drink button. A drink that fails to send for
any reason but an answer from the server (not an `ApiError`) goes into `PendingDrinkStore` with its time and a random
`clientId`, counts on the drink screen meanwhile, and `sendPendingDrinks` sends it later (on start, back on screen, after
a drink got through, when the WebSocket reconnects, and every 30 seconds while any wait); the server logs a `clientId`
once (`DrinkLogs.clientId`) and only notifies friends of drinks less than an hour old. `PendingDrinkStore.send` does the
sending for both the app and the widget, which share the store.
**Badges:** a drink that reaches today's goal returns the streak it made (`DrinkLogDto.streakDays`); one of
`STREAK_MILESTONES` (7, 30, 100, 365) notifies friends (`Notification.FriendStreak`) and gets its own message in the app.
`StatsDto.bestStreakDays`, which the stats screen's badges show, is the longest run in the logs read or
`Users.bestStreakDays`, whichever is longer; the latter is kept when a goal is reached, so a badge stays earned.
The leaderboard's entries carry this week too (`computeWeek` in `Stats.kt`, Monday to today); the friends screen
switches between Today, the server's order, and This week, ranked in the app (`Leaderboard.kt`).
**Export:** the account menu's Export history pages through `/me/drinks` (`AppViewModel.exportHistory`) and builds a
CSV in the app's language (`HistoryExport.kt`: `;` for Swedish spreadsheets, a byte order mark for Excel), which `App`'s
`saveFile` hands to the platform: Android's document picker (`MainActivity`), the web app's download or, on iPhones and
iPads, the share sheet (`main.kt`). The item is hidden where there is no `saveFile` (iOS for now).
Platform pieces are injected as interfaces from `MainActivity` / `MainViewController`: `PushRegistration`,
`ReminderScheduler` (Android only; the web app's reminders come from the server), and secure `Settings` (on Android `EncryptedSettings` over plain
SharedPreferences, each value AES-GCM-encrypted with a Keystore key, see `androidApp/.../SecureSettings.kt`, which moves
settings over from the deprecated EncryptedSharedPreferences once; Keychain on iOS) used by `SessionStore`, `ReminderStore`, `ServerUrlStore`, `ThemeStore` and `CustomAmountStore` (the drink
screen's last amount option, which the user types in).
The Android home screen widget
(`androidApp/.../DrinkWidget.kt`, Jetpack Glance) reads the same secure settings for the session and server
(`ServerConfig.chosenUrl`), logs water through `DrinkWaterApi` and reschedules the reminder like `AppViewModel`; it
refreshes every half hour and when `MainActivity` stops. Offline it puts the glass in `PendingDrinkStore` (it remembers
the server's first drink, water, for that) and sends what waits on its next update.

**Theme.** `Theme.kt`: `DrinkWaterTheme` picks the app's light or dark palette from the `ThemeChoice` in `ThemeStore`
(device setting by default, `isSystemInDarkTheme`), chosen under Appearance in the account menu. Water blue is the one
colour that carries meaning (what you drank, what is selected or pressable); `Colors.shallow`, `midWater`, `muted` and
`sun` (streaks only) are extensions next to the palette. Fredoka (headings, numbers) and Figtree (text) are variable
fonts in `composeResources/font`, their OFL licences in `composeResources/files/licenses`. Shared pieces are in
`ui/Brand.kt`: `WaterTank` (the drink screen's tank, which draws its content twice so text turns white below the
water line), `WaterBar`, `Segmented`, `Avatar`, `RowGroup`, the drop and bar icons, and `flat()`/`waterButton()` for
filled buttons. Use theme colours, not fixed ones (the QR code's white box and the tank's water are the exceptions);
`App` wraps everything in a `Surface` so text outside a `Scaffold` follows the theme. Before Compose draws,
`index.html` and Android's `themes.xml` (`values` and `values-night`) show the same background colours, and
`MainActivity` sets the system bar icons from the theme the app uses (`onDarkTheme`), since the app draws behind them.

**Web target.** `wasmJsMain/main.kt` uses localStorage for `Settings` and the page's own origin as the server.
Compose doesn't know a browser's safe area (an iPhone's home indicator under a web app on the home screen), so
`main.kt` reads `env(safe-area-inset-*)` from an invisible element and passes it to `App` as `safeArea`, which adds it
to `WindowInsets.safeDrawing`; the bottom edge goes to the bottom navigation, whose background reaches under it.
`WebPush.kt` is both its `PushRegistration` and its `NotificationPrompt` (the "Turn on" banner in `MainScreen`;
browsers only ask for permission from a click), and `resources/sw.js` shows the pushes. Its `token()` throws
`PushUnavailable` when the browser won't subscribe (Brave keeps push off unless "Use Google services for push
messaging" is on, `blockedByBrave`) or doesn't answer within 15 s; `AppViewModel` only says so when the user just asked
(`enablePush`), and a refused permission from the banner gets `notificationsBlocked`. Browsers can't schedule a
notification, so the web app's reminders come from the server: `WebPush.remindersFromServer` makes `AppViewModel`
send the device's `ReminderSettings` and time zone with every `registerDevice`.
Playwright's Chromium can't subscribe to a real push service (no Google API keys, and none in incognito contexts). Time zones need the `@js-joda/timezone` npm package it references.
`index.html` refuses to load the app without WasmGC (Safari < 18.2), and shows "DrinkWater stopped working" with a
Reload button and the error when the app dies anyway (kotlinx.coroutines' "Exception while trying to handle coroutine
exception", or a WebAssembly trap); it builds that screen on demand, because `ComposeViewport` empties `<body>`. Safari 27.2 shows a blank white page without
any error because of a WebKit bug with floating-point arguments in tail calls, which every Skia call from Skiko's
`skiko.mjs` is; `composeApp/webpack.config.d/skikoNoTailCall.js` adds a loader (`composeApp/webpack/skikoNoTailCall.cjs`)
that moves those calls into a `try`, and fails the build if a tail-call wrapper reaches the bundle. Remove both once
Safari ships the fix. Compose web draws on a canvas, so to check
UI changes drive it with Playwright (Chromium is preinstalled) by tapping coordinates and reading screenshots.

**Server address.** Release builds start on a URL set at build time so the domain stays out of the repository
(`drinkwater.releaseServerUrl` Gradle property or `local.properties` on Android, where `checkReleaseServerUrl` fails
release builds without an `https://` one and CI passes a placeholder; the version comes from `drinkwater.version` or
the newest `v*` tag, `versionCode` = major·10000 + minor·100 + patch, and `checkReleaseVersion` fails signed builds
without one; `RELEASE_SERVER_URL` in `Local.xcconfig` on iOS)
and can switch to other `https://` servers from the login screen (`ServerConfig.httpsOnly`). Debug builds use a dev URL set at build time
(`drinkwater.serverUrl` Gradle property or `local.properties` on Android, `DEV_SERVER_URL` in
`iosApp/Configuration/Config.xcconfig` / untracked `Local.xcconfig` on iOS) and can switch to any server, HTTP
included. Plain HTTP is only allowed in debug (`androidApp/src/debug/AndroidManifest.xml`, `NSAllowsLocalNetworking`).

## Conventions

- Code comments are in English. KDoc explains why, not what; match the existing density.
- UI text is never written inline: it is in `composeResources/values/strings.xml` (English) and
  `values-sv/strings.xml` (Swedish), always both (Compose resources don't take Android's backslash escapes: write `'`
  and `"` as they are, or Swedish ” ”), read with `stringResource` / `pluralStringResource` in composables
  and `getString` in `AppViewModel`. `appLanguage()` is the app's `Language` (shared `api/Language.kt`) for text made in
  code: `Notification.describe(language)`, `drinkName`/`drinkLabel` (the server's drinks, seeded by `DatabaseFactory` and
added to older databases on start-up, have Swedish names that these translate), weekday and month
  names in `TimeFormat.kt`. `DrinkWaterApi(language = …)` sends it as `Accept-Language`, so the server's messages
  match: give each `ApiException` the apps can show a `swedish` text. Devices register their language too, and pushes
  (`NotificationService`, `reminderMessage`) are written in it. Android's own reminder notification uses
  `res/values{,-sv}/strings.xml`, and `index.html` has its own Swedish for the pages it shows itself.
- Library versions live in `gradle/libs.versions.toml`; reference them as `libs.*`.
- `drinkwater.db`, `local.properties`, `Local.xcconfig`, `androidApp/google-services.json` and `*service-account*.json` (the FCM server key) are
  gitignored; keep it that way.
