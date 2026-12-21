# Working on the code

`CLAUDE.md` in the repository's root explains the architecture in more detail.

## How it fits together

```
 Android app ──┐
               ├──HTTPS──▶ Cloudflare Tunnel or Tailscale Funnel ──▶ server (Docker on your VM)
 web app ──────┘                                                     ├─ API, WebSocket, push, reminders
 (served by the server)                                              ├─ the web app itself
                                                                     └─ SQLite database
```

Everything is Kotlin, in four Gradle modules:

| Module | What it is |
|---|---|
| `server` | Ktor server: accounts (JWT), friends, drinks, stats, notifications over WebSocket, push to Android (Firebase) and the web (Web Push), reminders for the web app, an admin panel. SQLite through Exposed. |
| `shared` | The API's request and response types and `DrinkWaterApi`, the one HTTP client for it, used by the apps and the server's tests. |
| `composeApp` | The app's UI in Compose Multiplatform, built for Android, the web (Kotlin/Wasm) and iOS. |
| `androidApp` | The Android app: `MainActivity`, push, reminders and secure storage on Android, around `composeApp`'s UI. |

`iosApp` is the Xcode project for the native iOS app, which needs a paid Apple developer account to share, so iPhones
normally use the web app. `setup.sh`, `compose.yaml` and the `Dockerfile` run the server on a Docker host.

GitHub Actions (`.github/workflows/build.yml`) runs the server and app tests on every pull request and every change to
`main`, and builds the Android APKs, the web app and the server's Docker image. Releases are described in
[android.md](android.md#releases).

## Running it locally

```
./gradlew :server:run                               # the server on http://localhost:8080, with drinkwater.db in server/
./gradlew :composeApp:wasmJsBrowserDevelopmentRun   # the web app on http://localhost:8081, API calls go to :8080
./gradlew :server:test                              # server tests
./gradlew :composeApp:testAndroidHostTest           # app tests
```

The server serves the web app itself, so the app always talks to the server it was loaded from.
`./gradlew :composeApp:wasmJsBrowserDistribution` builds it into `composeApp/build/dist/wasmJs/productionExecutable`,
and `:server:run` then serves that build at http://localhost:8080/. When running the server from this checkout it
finds the build automatically; elsewhere, point `WEB_APP_DIR` at a copy of it. CI uploads the build as the
`drinkwater-web` artifact. The web app needs Safari 18.2 (iOS 18.2) or later; older browsers get a page asking them to
update.

To run the native apps against a local server:

- Android emulator: works out of the box; the app talks to `http://10.0.2.2:8080`, the emulator's alias for your
  machine.
- Android device: add `drinkwater.serverUrl=http://<your-computer-ip>:8080` to `local.properties`, or build with
  `-Pdrinkwater.serverUrl=...`.
- iOS simulator: uses `http://localhost:8080`.
- iPhone: create `iosApp/Configuration/Local.xcconfig` with `DEV_SERVER_URL = http:/$()/<your-computer-ip>:8080`
  (`//` starts a comment in xcconfig files). The file is not checked in.

Any build can also switch server without rebuilding: tap **Server: …** at the bottom of the login screen.

## Server configuration

The server reads its configuration from environment variables:

- `JWT_SECRET`: secret used to sign tokens. Required outside development mode.
- `DATABASE_URL`: JDBC URL, defaults to `jdbc:sqlite:drinkwater.db`.
- `FCM_SERVICE_ACCOUNT_FILE`: path to a Firebase service account key. Optional; enables push to the Android app. The
  image sets it to `/run/firebase/service-account.json`, where `compose.yaml` mounts `firebase/` from next to itself.
- `WEB_PUSH_SUBJECT`: a `mailto:` address or `https://` URL where push services can reach you. Optional; enables push
  notifications to the web app. `WEB_PUSH_KEYS_FILE` is where the server keeps its web push keys, default
  `vapid.keys`.
- `WEB_APP_DIR`: the built web app to serve at `/`. Optional, see above.
- `TRUSTED_CLIENT_IP_HEADER`: header a hosting proxy puts the client's address in, e.g. `CF-Connecting-IP` behind a
  Cloudflare Tunnel. Set it behind such a proxy, otherwise all users share one rate limit; never set it without one,
  or clients can choose their own address.
- `ADMIN_TAILSCALE_USERS`: comma-separated Tailscale logins allowed into the [admin panel](hosting.md#admin-panel).
  The panel only runs when this is set.
- `ADMIN_PORT` and `ADMIN_HOST`: where the admin panel listens, default `127.0.0.1:8090`.
- `FEEDBACK_GITHUB_REPO`: the GitHub repository (`owner/name`) the admin panel's Create issue button opens new issues
  in. Images built by this repository's CI already carry the repository they came from; this replaces it.
- `DRINKWATER_VERSION`: the version `/version` reports and the apps show. The image sets it: `1.2.3` for a release,
  `main (6ce0990)` for a build of `main`. Default `dev`.
- `ANDROID_APP_CERT_SHA256`: SHA-256 fingerprints (`AB:CD:…`, comma-separated) of the keys the Android app is signed
  with, so that invite links open the app, see [Invite links that open the app](android.md#invite-links-that-open-the-app).
  Release images already carry the release key's as `BUILT_IN_ANDROID_APP_CERT_SHA256`, which this replaces.
  `ANDROID_APP_PACKAGE` is its package, default `org.erbeenjoyers.drinkwater`.

## Server API

Login, registration, password changes and account deletion share a limit of 10 requests a minute per client
address and answer `429 Too Many Requests` beyond that.

All request and response types live in `shared/src/commonMain/kotlin/org/erbeenjoyers/drinkwater/api`, and the client
in `shared/src/commonMain/kotlin/org/erbeenjoyers/drinkwater/client`, so the app and the server use the same models.
Endpoints marked 🔒 need an `Authorization: Bearer <token>` header. Browsers can't send that header when they open a
WebSocket, so the web app sends its token for `/notifications` as the subprotocols `drinkwater, <token>` instead.

| Method | Path | Description |
|---|---|---|
| POST | `/auth/register` | Create an account, returns a token |
| POST | `/auth/login` | Log in, returns a token |
| GET 🔒 | `/me` | The logged-in user |
| POST 🔒 | `/auth/refresh` | A fresh token for the same session; the app swaps its token at most once a day while in use |
| PUT 🔒 | `/me/password` | Change password; returns a new token and logs out every other device. Optional `keepDevice`: this device's push token, which keeps getting pushes |
| POST 🔒 | `/me/logout-others` | Log out every other device without changing the password; returns a new token. `keepDevice` as above |
| DELETE 🔒 | `/me` | Delete the account and everything in it (the password is asked for again) |
| GET 🔒 | `/friends` | List friends |
| DELETE 🔒 | `/friends/{friendId}` | Remove a friend |
| GET 🔒 | `/friends/requests` | Incoming and outgoing friend requests |
| POST 🔒 | `/friends/requests` | Send a friend request by username (accepts it if they already asked you) |
| POST 🔒 | `/friends/requests/{id}/accept` | Accept an incoming request |
| DELETE 🔒 | `/friends/requests/{id}` | Decline an incoming or cancel an outgoing request |
| GET 🔒 | `/me/invite` | Your invite code, made on first use. The apps share it as `https://<server>/invite#<code>` and as a QR code of that link |
| POST 🔒 | `/me/invite/reset` | A new invite code; links with the old one stop working |
| POST 🔒 | `/friends/invite` | Become friends at once with whoever the `code` in the body is the invite of (no request to accept: sharing the link was the consent) |
| POST 🔒 | `/friends/{friendId}/nudge` | Remind a friend to drink (at most once every five minutes per friend) |
| POST 🔒 | `/friends/{friendId}/drinks/{logId}/cheers` | Raise a glass to a friend's drink, the `logId` of their `friend_drank` notification; they get a `cheers` notification. Once per drink, within a day of it (409 the second time, 404 later or for a drink that isn't theirs) |
| GET 🔒 | `/friends/leaderboard` | You and your friends with today's total, goal and streak, most drunk today first, and this week's total and days at the goal (`weekMl`, `weekGoalDays`, Monday to today), which the app ranks by when switched to the week. `tz` as for `/me/stats` |
| GET | `/drinks` | Available drinks |
| POST 🔒 | `/drink` | Log a drink with an optional `amountMl` (default 250) and `timeZone`; friends get notified, also when it takes you past your daily goal. A drink sent later, e.g. saved while offline, gives `loggedAt` (epoch ms, up to 30 days back) and a `clientId`, so sending it twice logs it once; friends only hear of it if it is less than an hour old. When it reaches today's goal, `streakDays` in the answer is the streak it made, and friends are told when that is one of the badge streaks (`STREAK_MILESTONES`) |
| GET 🔒 | `/me/drinks` | Your own logs, newest first. Optional `from`, `to` (epoch ms) and `limit` |
| DELETE 🔒 | `/me/drinks/{id}` | Remove one of your logs |
| GET 🔒 | `/me/stats` | Today's total, daily goal, streak, best streak (for the badges) and the last seven days, or the last `days` (up to 366). `tz` is an IANA time zone such as `Europe/Stockholm` (default UTC) |
| PUT 🔒 | `/me/goal` | Set your daily goal in ml |
| POST 🔒 | `/me/feedback` | Send an idea or a problem (`text`, up to 2000 characters, with the app's `platform` and `appVersion`) to the [admin panel](hosting.md#admin-panel); at most ten a day |
| PUT 🔒 | `/me/devices` | Register this device for push: its FCM token, or a browser's push subscription (`WEB`). Optional `reminders` and `timeZone` make the server push its drink reminders; `weeklySummary`, `friendDrinks`, `friendGoals` and `nudges` (all default true) say which notifications it wants, and `deviceId` is the app's own id for the device, which it also connects to `/notifications` with. `appShowsPush` (the Android app) gets the pushes as FCM data, with what the Cheers button on a friend's drink needs |
| GET | `/push/web-key` | The key browsers subscribe to web push with; 404 when web push is off |
| DELETE 🔒 | `/me/devices/{token}` | Stop pushing to a device, e.g. on log-out |
| WS 🔒 | `/notifications` | Live notifications as JSON while the app is open. `device` names the device as it registered, so that it isn't pushed what it already shows |
| GET | `/health` | `OK` when the server is up and can reach its database, otherwise 503. For Docker and uptime monitors |
| GET | `/version` | The version the server runs, which the apps show under the login form and in the account menu |
| GET | `/invite` | The web app, for invite links (the code is in the fragment, which the browser keeps to itself) |
| GET | `/.well-known/assetlinks.json` | Lets the Android app open invite links; 404 without a fingerprint (release images have one built in, `ANDROID_APP_CERT_SHA256` sets another) |
