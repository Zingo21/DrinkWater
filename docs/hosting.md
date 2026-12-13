# Running the server

The [README](../README.md#setting-up-your-own-server) has the steps for setting up a server. This page has the rest:
what the setup does, updates, the admin panel and the things to know once it runs.

The server runs in Docker on any Linux machine, for example a VM on a Proxmox server at home, with the database in a
Docker volume. GitHub Actions builds the server and the web app into a Docker image for every
[release](android.md#releases), after the tests pass, and publishes it as `ghcr.io/zingo21/drinkwater`. The machine
only needs Docker, `compose.yaml` and a `.env`; it never sees the source code, Java or Gradle.

## Tailscale Funnel or Cloudflare Tunnel

Either one makes the server reachable over HTTPS from anywhere, without opening ports in the router and without a
public IP address.

- [Tailscale Funnel](https://tailscale.com/kb/1223/funnel) gives an address Tailscale makes from the machine's name,
  such as `https://drinkwater.tail1234.ts.net`. It needs only a free Tailscale account, which the
  [admin panel](#admin-panel) uses too, and the traffic stays encrypted all the way to the machine.
- A [Cloudflare Tunnel](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/) gives an
  address on your own domain. It needs a free Cloudflare account and a domain whose DNS Cloudflare manages.
  Cloudflare decrypts the traffic on its way through.

The address is built into the Android app you release, and iPhones have to add the web app to the Home Screen again
and turn notifications on again after it changes. The server itself never needs to know it.

## What setup.sh does

It installs Docker, asks whether to use Cloudflare or Tailscale Funnel, then the tunnel token (Cloudflare) and an
e-mail address for [web push](push-notifications.md#web-app), creates `~/drinkwater/.env` with a random JWT secret,
asks whether to install updates automatically, and starts the server. With Funnel it also installs Tailscale, shows a
link to log in with, and the first time a link to allow Funnel and HTTPS certificates in your tailnet; it ends by
printing the address. Running it again is safe: it keeps `.env`, and so the choice, and the database. It also fetches
the newest `compose.yaml`.

Keep `JWT_SECRET` in `.env`: changing it later logs everyone out. If the machine can't pull the image (`denied` or
`unauthorized`), the package is private: on GitHub open your profile → Packages → drinkwater → Package settings and
change its visibility to public. The image holds no secrets; those are in `.env`.

A VM in Proxmox: turn on "Start at boot" so the app comes back after a power cut.

## Updates

The machine runs the newest [release](android.md#releases). With automatic updates on, it installs a new one within
five minutes of publishing it. Otherwise, on the machine:

```
~/drinkwater/update.sh
```

It pulls the newest image, restarts the server and waits until it passes its health check, and fails if it
doesn't; then `docker compose logs server` in `~/drinkwater` says why. The database and `.env` are kept, and new
database columns are added on start. Running `setup.sh` again also fetches a newer `compose.yaml`.

To stay on or go back to a version, add `DRINKWATER_IMAGE=ghcr.io/zingo21/drinkwater:1.2.3` to `.env` and run
`update.sh`; remove the line to follow the releases again. `:main` follows every change on `main` instead, and
`:sha-<first 7 characters of a commit>` is any single commit on it. Which one runs shows at the bottom of the login
screen and in the account menu: `Version 1.2.3`, or `Version main (6ce0990)` for an image of `main`.

Automatic updates are a systemd timer: `sudo systemctl disable --now drinkwater-update.timer` turns them off, running
`setup.sh` again and answering yes turns them on.

## Admin panel

The admin panel lists everyone with when they joined, their last drink, drinks in the last week and friends, and
can reset a password or delete an account. Under Feedback it shows the ideas and problems people sent with Suggest an
idea in the app's account menu, with who sent them from which app and version; mark each one done once dealt with.
Create issue opens GitHub's page for a new issue in the repository the image was built from (or
`FEEDBACK_GITHUB_REPO`), filled in with the message and the app it came from but not who sent it, since issues are
public; check it and submit.

Only you can reach it: it is a separate port that is published on the machine's own 127.0.0.1, and
[Tailscale](https://tailscale.com) makes that port reachable from your own devices and nobody else's. The app itself
stays on the Cloudflare Tunnel or Funnel as before.

1. Install Tailscale on the machine and log in with your Tailscale account (already done with Funnel):
   ```
   curl -fsSL https://tailscale.com/install.sh | sh
   sudo tailscale up
   ```
2. Add the Tailscale logins that may use the panel to `~/drinkwater/.env` (comma-separated; `tailscale status`
   shows yours). Without this line the panel doesn't run.
   ```
   echo "ADMIN_TAILSCALE_USERS=you@example.com" >> ~/drinkwater/.env
   ```
3. Run `~/drinkwater/update.sh` so the server picks it up, then make the panel reachable in your tailnet:
   ```
   sudo tailscale serve --bg --https=8443 8090
   ```
   The first time it asks you to turn on HTTPS certificates for the tailnet and prints a link for it.
4. Open `https://<machine-name>.<tailnet>.ts.net:8443/` on a phone or computer that is signed in to Tailscale.

The panel has no login of its own. `tailscale serve` tells it who is asking, in a `Tailscale-User-Login` header it
removes from incoming requests first, and only the logins in `ADMIN_TAILSCALE_USERS` get in. It refuses anything
that came through Tailscale Funnel, and changes must be posted from its own pages, so another site can't make your
browser reset or delete anything. Every reset and deletion is logged with who did it (`docker compose logs server`).

Never add port 8090 as a public hostname in the Cloudflare tunnel: Cloudflare doesn't remove Tailscale's headers,
so anyone could claim to be you.

## When a friend is locked out

There is no e-mail, so a forgotten password can't be reset from the app. Whoever runs the server gives the user a new
password instead, with the admin panel or on the machine, in `~/drinkwater`:

```
docker compose exec server sh /app/bin/server reset-password <username>
```

It prints a random password, logs the user out on all devices and can run while the server is up. The user can then
log in and pick their own password under the account menu (the icon at the top right).

Outside Docker, run `./gradlew :server:run --args="reset-password <username>"`, or
`server/build/install/server/bin/server reset-password <username>` with an installed server
(`./gradlew :server:installDist`), from the same directory or with the same `DATABASE_URL` as the server.

## Running your own fork

The setup above runs the image this repository publishes. To run your own changes, or an Android app of your own
together with the server from the same release, fork the repository and let your fork's GitHub Actions build both.
Its images are published as `ghcr.io/<your GitHub name>/drinkwater`. On the machine, run `setup.sh` from your fork
(or with `DRINKWATER_REPO=<you>/DrinkWater` in front of `bash`) and add to `.env`:

```
DRINKWATER_IMAGE=ghcr.io/<your GitHub name>/drinkwater:latest
```

[docs/android.md](android.md) explains the secrets your fork needs for releases.

## Notes

- The server's port is only published on the machine's own 127.0.0.1, for Funnel, so from outside it is only
  reachable through the tunnel or Funnel. That is why it can trust their header with the caller's address for rate
  limiting, `TRUSTED_CLIENT_IP_HEADER` in `.env`: `CF-Connecting-IP` from Cloudflare, `X-Forwarded-For` from Funnel,
  which both replace whatever the caller sent. To try it on your home network without either, add
  `ports: ["8080:8080"]` to the `server` service in `compose.override.yaml` (below), but remove it again before going
  live.
- Switching between Cloudflare and Funnel later: change `DRINKWATER_ACCESS`, `COMPOSE_PROFILES` (`cloudflare` or
  nothing) and `TRUSTED_CLIENT_IP_HEADER` in `.env` to what `setup.sh` writes for the other one, and turn Funnel on or
  off with `sudo tailscale funnel --bg 8080` / `sudo tailscale funnel reset`. Mind the new address, see above.
- To hear when the server is down, point an uptime monitor (UptimeRobot's free plan, for example) at
  `https://<your hostname>/health`. It checks the whole way in, tunnel included. `docker ps` on the machine also shows
  the server as `healthy` or `unhealthy`, but Docker doesn't restart an unhealthy container on its own; it does
  restart one that exits, which the server does when it runs out of memory.
- Back up the VM with Proxmox's scheduled backups (Datacenter → Backup). The database is the Docker volume inside it.
- Changes of your own to the containers go in `~/drinkwater/compose.override.yaml`, which Docker Compose merges into
  `compose.yaml`; `setup.sh` replaces `compose.yaml` but leaves the override alone. Push to the Android app needs
  none: its key goes in `~/drinkwater/firebase/` (see [Push notifications](push-notifications.md#android-app)).
- Keep it to one server container: the database, the live notification connections and the rate limits are all local
  to it.
- The image also runs on any other Docker host or service: mount a volume at `/data` and set `JWT_SECRET`.
