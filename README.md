# DrinkWater

An app for reminding yourself and your friends to drink water. You log what you drink and see how close you are to
your daily goal, and your friends get a notification when you drink, reach your goal or nudge them to have a glass.

It runs as an Android app and as a web app that iPhones add to the Home Screen. Both talk to a small server that you
host yourself, for example on a VM at home. There is no shared public server: whoever sets one up runs it for their
own group of friends.

## What it does

- Accounts with a username and password, no e-mail needed.
- Friends by invite link, QR code or username, and a leaderboard for today or this week.
- Water, coffee, tea and more in one tap, a daily goal, streaks, badges and your history. Drinks logged offline are
  sent later, and the whole history exports to a spreadsheet.
- Nudges, a Cheers button on friends' drinks, push notifications, reminders when you haven't had anything for a
  while, and a summary every Sunday.
- A home screen widget on Android, dark mode, and English and Swedish.

## Just want to use it?

Ask whoever runs the server for its address. On an iPhone, open it in Safari and tap Share → Add to Home Screen.
On Android, install the APK they send you, or use the web app in the browser.

## Setting up your own server

You need:

- A Linux machine that is always on, with Ubuntu or Debian. A VM with 2 CPUs, 2 GB of memory and 20 GB of disk is
  plenty.
- A free [Tailscale](https://tailscale.com) account, or a [Cloudflare](https://www.cloudflare.com) account with a
  domain of your own.

You don't need to open any ports in your router or have a public IP address.

### 1. Choose how your friends reach the server

- Tailscale Funnel gives you an address like `https://drinkwater.tail1234.ts.net`. It only needs the Tailscale
  account. Pick this one if you are unsure.
- A Cloudflare Tunnel gives you an address on your own domain, like `https://drinkwater.example.com`. The domain's DNS
  has to be managed by Cloudflare.

Decide before your friends start using it. If the address changes later, everyone has to set the app up again.

With Cloudflare, create the tunnel first:

1. In the Cloudflare dashboard, go to Zero Trust → Networks → Tunnels and create a tunnel of type Cloudflared.
   Choose Docker as the environment and copy the token from the command it shows (the long string after `--token`).
2. Add a public hostname, for example `drinkwater.example.com`, with service type `HTTP` and URL `server:8080`.

### 2. Run the setup script

Log in to the machine as your own user (not root) and run:

```
curl -fsSL https://raw.githubusercontent.com/Zingo21/DrinkWater/main/setup.sh | bash
```

The script installs Docker and asks a few questions:

- Cloudflare or Tailscale.
- The tunnel token, if you chose Cloudflare.
- An e-mail address for push notifications in the web app. Give one, or notifications stay off.
- Whether to install updates automatically. Answer yes.

With Tailscale it shows a link to log in with, and the first time also a link to allow Funnel and HTTPS
certificates. When it is done it prints the server's address. You can run the script again at any time; it keeps your
settings and the database.

With Tailscale, the address comes from the machine's name. To get a nicer one, rename the machine in the
[Tailscale admin console](https://login.tailscale.com/admin/machines), for example to `drinkwater`, before you give the
address to anyone.

### 3. Check that it works

Open `https://<your address>/health` in a browser. It should say `OK`. The app itself is at `https://<your address>/`:
create an account there and send the address to your friends.

### 4. Install the apps

- iPhone and iPad: open the address in Safari and tap Share → Add to Home Screen. This needs iOS 18.2 or later.
  Notifications only work in the app on the Home Screen, not in a Safari tab.
- Android: download the newest APK under [Releases](https://github.com/Zingo21/DrinkWater/releases) and install it.
  On the login screen, tap **Server: …** at the bottom and enter your address.

The APK from this repository can't give push notifications on your server, since those go through a Firebase project
of your own. For that, build the Android app yourself: [docs/android.md](docs/android.md).

### Afterwards

- Updates install by themselves within five minutes of a new release. Without automatic updates, run
  `~/drinkwater/update.sh` on the machine.
- If a friend forgets their password, run this in `~/drinkwater` and give them the new password it prints:
  ```
  docker compose exec server sh /app/bin/server reset-password <username>
  ```

## More documentation

- [docs/hosting.md](docs/hosting.md): running the server. Updates, the admin panel, backups, monitoring and switching
  between Tailscale and Cloudflare.
- [docs/push-notifications.md](docs/push-notifications.md): push in the web app and on Android, reminders and the
  weekly summary.
- [docs/android.md](docs/android.md): building and releasing the Android app yourself, with the signing key, GitHub
  secrets and invite links that open the app.
- [docs/development.md](docs/development.md): working on the code. How it is built, running it locally,
  configuration and the API.

## License

MIT, see `LICENSE`.
