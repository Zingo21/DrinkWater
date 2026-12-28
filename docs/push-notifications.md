# Push notifications and reminders

A device with the app open gets notifications over the WebSocket; the user's other devices get them as pushes: the
Android app through Firebase Cloud Messaging (FCM), the web app with Web Push. Each is off until it is set up. With
the app open on a computer, the phone in the pocket still gets the push. Under the settings icon each device chooses
what it wants: what friends drink, friends' goals and badges, nudges and cheers, and the summary of the week. Friend requests
always come.

## Web app

1. Give the server a contact address for the push services. Apple's rejects pushes without one. `setup.sh` asks for
   it, so skip this step if you gave it there. Otherwise, on the machine:
   ```
   echo "WEB_PUSH_SUBJECT=mailto:you@example.com" >> ~/drinkwater/.env
   ~/drinkwater/update.sh
   ```
   The server makes its web push keys on first start and keeps them in the data volume
   (`/data/vapid.keys`). Keep that file: browsers subscribed with one key can't be reached with another.
   `docker compose logs server | grep "Push to"` in `~/drinkwater` should now say the web app's push is on.
2. In the web app a banner offers to turn notifications on; tapping **Turn on** asks the browser.
   On an iPhone this only works in the app added to the Home Screen, not in a Safari tab, and the banner says so
   there. The Home Screen app has its own storage, so log in again in it.

The server only sends to the browsers' own push services (Google, Mozilla, Apple and Microsoft) and refuses
subscriptions that point anywhere else.

## Android app

The app gets push through Firebase Cloud Messaging, which is free for this. It takes a Firebase project, a file in the
app and a key on the server, so it needs an APK you build and [release](android.md) yourself.

1. Create a project in the [Firebase console](https://console.firebase.google.com) (Google Analytics isn't needed)
   and add an Android app with the package name `org.erbeenjoyers.drinkwater`. Download its `google-services.json`.
2. The app: add the file's whole content as the repository secret `GOOGLE_SERVICES_JSON` (see
   [the secrets](android.md#once-the-secrets)); the next release's APK has Firebase. For builds of your own, put the
   file in `androidApp/` instead; the build picks it up when it is there. It is gitignored: keep it out of the
   repository.
3. The server: under Project settings → Service accounts, generate a private key, a JSON file. This one is a real
   secret: it lets anyone send pushes as your project. Copy it to the Docker host as
   `~/drinkwater/firebase/service-account.json`, e.g. `scp key.json vm:drinkwater/firebase/service-account.json`, then
   on the host:
   ```
   cd ~/drinkwater && chmod 600 firebase/service-account.json && docker compose restart server
   docker compose logs server | grep "Push to"
   ```
   which should say the Android app's push is on. A host set up before this needs `setup.sh` run again once for the
   `compose.yaml` that mounts the folder (it keeps your `.env`), and a server release that looks there. Outside Docker,
   point `FCM_SERVICE_ACCOUNT_FILE` at the key.
4. Install the new APK. It registers for push when it starts, and from Android 13 asks to allow notifications.
   The app shows the pushes itself, so a friend's drink comes with a Cheers button that works without opening the
   app. APKs from before that button get the pushes as before, shown by Firebase, without it.

Without these the app and the server work as before, just without push. A key that is missing or isn't a service
account key leaves Android push off and says so in the log; the server runs on. The native iOS app does not
register for push; iPhones get it through the web app.

## Reminders

The Android app and the web app can remind you to drink when you haven't logged anything for a while. Turn it
on under the settings icon in the top bar, where you also choose how long to wait and between which hours
reminders are allowed. They stop for the day once you reach your goal. The settings belong to the device, so a
phone and a computer can remind differently.

- Android schedules them on the phone itself, so they need neither the server nor Firebase.
- The web app can't: a browser can't show a notification at a set time. It sends its settings and time zone
  to the server along with its push subscription, and the server checks every minute whose reminder is due and
  pushes it (`services/ReminderService.kt`). So they need [web push](#web-app) turned on, notifications allowed
  (on an iPhone in the Home Screen app), and the server running. Reminders due while it was down are skipped.

Both work out the times with the same function, `nextReminder` in `shared`. The native iOS app has no reminders.

## Weekly summary

The reminders dialog also turns the weekly summary on or off (it is on unless turned off). Every device that gets push
notifications sends that choice and its time zone when it registers, and on Sunday at 19:00 in that time zone the
server pushes how many of the last seven days, Monday to Sunday, reached the goal and the average a day
(`services/WeeklySummaryService.kt`). A week with nothing logged gets no summary, and one due while the server was
down is skipped. It needs push like any other notification: Firebase on Android, web push in the web app.
