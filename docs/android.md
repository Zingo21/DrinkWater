# Building and releasing the Android app

The APK under this repository's Releases works with any server: tap **Server: …** on the login screen and enter its
address. Build your own when you want the app to start on your server's address, push notifications through your own
Firebase project, or invite links that open the app instead of the browser. You do that in a fork of this repository,
where GitHub Actions builds everything for you.

## Releases

A release is a version of both the app and the server. Publish one on GitHub and Actions does the rest
(`.github/workflows/release.yml`): it runs the tests, builds the signed APK and attaches it to the release as
`drinkwater-1.2.3.apk`, and publishes the server image as `ghcr.io/<owner>/drinkwater:1.2.3` and `:latest`. Servers with
automatic updates install it within five minutes; the others on `update.sh`.

To make one: on GitHub open Releases → Draft a new release, type a new tag such as `v1.2.3` (higher than the last),
press Generate release notes and Publish. Then send your friends the link to the release; the APK installs over the
previous one and keeps what is on the phone. `git tag v1.2.3 && git push origin v1.2.3` works too.

Every pull request and every change to `main` runs the tests and builds too (`.github/workflows/build.yml`), and on
`main` publishes the image as `:main`, for trying out what is on `main`. Servers only follow `:latest`, so they
only update when you publish a release.

### Once: the secrets

The workflow needs the signing key and the server address, under the repository's Settings → Secrets and variables →
Actions. Secrets are encrypted and never shown, also in a public repository, but anyone with write access to the
repository could get at them through a workflow, so only give that to people you trust.

- Secrets: `ANDROID_KEYSTORE_BASE64` (the keystore file from [the signing key](#the-signing-key) as base64),
  `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` (`drinkwater` below) and `ANDROID_KEY_PASSWORD`. To get the base64
  on Windows, which copies it so you can paste it in:
  ```
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\drinkwater-release.jks")) | Set-Clipboard
  ```
  On Linux or macOS: `base64 -w0 drinkwater-release.jks` (`base64 -i drinkwater-release.jks` on macOS).
- Variable (the Variables tab): `RELEASE_SERVER_URL`, your server's address, for example
  `https://drinkwater.example.com`.
- Optional secret: `GOOGLE_SERVICES_JSON`, the whole content of the Firebase project's `google-services.json`, for push
  notifications on Android (see [Push notifications](push-notifications.md#android-app)). Without it the APK has none.

Keep using the same key: phones refuse an update signed with another one. Keep the backup of it too; GitHub won't
give the secret back.

## The signing key

Android only installs signed apps, and Play Store updates must be signed with the same key forever, so create one
key, keep it outside the repository and back it up together with its passwords. `keytool` comes with the JDK
(for example `C:\Program Files\Java\jdk-23\bin\keytool.exe` if it is not on your PATH):

```
keytool -genkeypair -v -keystore C:\path\to\drinkwater-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias drinkwater
```

To build a signed APK yourself as well, add to `local.properties` (untracked):

```
drinkwater.signing.storeFile=C:/path/to/drinkwater-release.jks
drinkwater.signing.storePassword=<keystore password>
drinkwater.signing.keyAlias=drinkwater
drinkwater.signing.keyPassword=<key password>
```

`./gradlew :androidApp:assembleRelease` then writes a signed APK to `androidApp/build/outputs/apk/release/`. The same
keys also work as `-P` Gradle properties. Without them the release build still works but is unsigned, which is what CI
builds. Normally GitHub builds the APK for you; building it yourself is for trying things out.

The version comes from git tags: `v1.2.3` makes `versionName` 1.2.3 and `versionCode` 10203, which Android compares
to decide whether an APK is an update, so minor and patch stay below 100. A local build takes the newest tag in your
checkout, or `-Pdrinkwater.version=1.2.3`; a signed build without either stops with an error.

## Server address

Release builds start on a server address set when building, so friends you give the app to don't have to type
anything and the domain stays out of the repository. They can still switch to another server, but only an
`https://` one: only debug builds allow plain HTTP.

- Android: releases take it from the `RELEASE_SERVER_URL` variable on GitHub. To build one yourself, add
  `drinkwater.releaseServerUrl=https://<your hostname>` to `local.properties`, or build with
  `-Pdrinkwater.releaseServerUrl=...`. Release builds stop with an error without it.
- iOS: add `RELEASE_SERVER_URL = https:/$()/<your hostname>` to `iosApp/Configuration/Local.xcconfig`. Without it a
  release build starts on no server and has to be pointed at one on the login screen. The native iOS app needs a paid
  Apple developer account to share, so iPhones normally use the web app.

## Invite links that open the app

An invite link (`https://<server>/invite#<code>`) opens the Android app instead of the browser when Android trusts that
the server and the app belong together. The app says it handles links to the release server's `/invite`, and the
server confirms it in `/.well-known/assetlinks.json` with the fingerprint of the key the app is signed with.

A release takes care of that: `release.yml` reads the fingerprint from the signing key in the repository secrets and
builds it into that release's server image, so a Docker host running your fork's `:latest` vouches for the APK from
the same release with nothing to set. Android checks when the app is installed or updated, so install the APK after
the host runs the release. Images built from `main` (`:main`) don't carry it, and invite links then open the web app,
which works just as well.

To use another key, or to run an image without one, set the fingerprint on the host instead; it wins over the built-in
one. Print it with

```
keytool -list -v -keystore /path/to/drinkwater-release.jks -alias drinkwater
```

and put its `SHA256:` line in the server's `.env` (several, comma-separated, for more than one key), then run
`update.sh`:

```
echo "ANDROID_APP_CERT_SHA256=AB:CD:…" >> ~/drinkwater/.env
```
