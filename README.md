# Quiz Buzzer

Quiz buzzer with player and admin logins. Spring Boot 3 (Java 17) + STOMP WebSocket backend that also serves a plain HTML/JS frontend (no build step). Player accounts are stored in **Firebase Firestore**.

- **Players:** open `/`, log in with the username and password the admin gave them, get a big buzz button.
- **Admin:** open `/`, press **Log in as admin**, enter the admin credentials, and you land on `/admin.html`. There you create player accounts, open/lock rounds, kick players and end the game.

## Run locally

```bash
ADMIN_PASSWORD=mysecret mvn spring-boot:run     # or run BuzzerApplication from Eclipse with that env var
```

Open http://localhost:8080, press **Log in as admin**, and log in as `admin` / `mysecret`. Create a few player accounts, then log in as those players in other browser windows (or private windows: each tab keeps its own login).

Without Firebase credentials the app keeps player accounts **in memory** (fine for testing, wiped on restart). To test against Firestore locally, also set `GOOGLE_APPLICATION_CREDENTIALS=path/to/service-account.json`.

If you don't set `ADMIN_PASSWORD`, the app generates a random one at startup and prints it in the log.

## Install as an app (PWA)

The buzzer is a Progressive Web App, so players can put it on their home screen and it opens full-screen like a normal app.

- **Android (Chrome, Edge, Samsung Internet):** an **Install the app on this device** link appears under the login buttons (or use the browser menu > *Install app*).
- **iPhone / iPad (Safari):** Share button > **Add to Home Screen** (the login page shows this hint on iOS).
- **Laptop (Chrome / Edge):** the install icon in the address bar.

Installing needs **https** (Render) or `http://localhost`. On a plain `http://192.168.x.x` LAN address the app still works but can't be installed.

What the service worker (`static/sw.js`) does: caches the pages, CSS, JS, fonts and icons so they open instantly, and shows a "You're offline" page when there's no connection. It always tries the network first, so a new deploy shows up right away. API calls and the WebSocket are never cached. **When you change files in `static/`, bump `CACHE_VERSION` in `sw.js`** so phones drop the old copies.

## Firebase setup (one time)

1. [Firebase console](https://console.firebase.google.com) > your project > **Build > Firestore Database > Create database** (Native mode, any region close to your server).
2. **Rules tab**: the server uses the Admin SDK, which bypasses rules, so lock out direct browser access completely:
   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /{document=**} { allow read, write: if false; }
     }
   }
   ```
3. **Project settings > Service accounts > Generate new private key**. This downloads a JSON file. Keep it secret and never commit it to git.

Accounts are stored in the `players` collection, one document per player (document id = lower-case username): `username`, `displayName`, `passwordHash` (BCrypt, never the plain password), `createdAt`.

## Deploy on Render

1. Push this folder to a GitHub repo.
2. Render: New > Web Service > pick the repo > Runtime: **Docker** (uses the included Dockerfile).
3. Environment variables:

| Variable | Value |
|---|---|
| `ADMIN_USERNAME` | admin login name (default `admin`) |
| `ADMIN_PASSWORD` | a long random password (**required**) |
| `FIREBASE_SERVICE_ACCOUNT` | the **entire contents** of the service-account JSON file (raw JSON or base64) |
| `ACCOUNT_STORE` | `firestore`, so the app refuses to start rather than silently using memory if the key is missing |

4. Deploy and open `https://<your-app>.onrender.com`.

Notes:
- **Run a single instance.** Accounts are in Firestore, but the live game (who is logged in, buzz order) is in memory, so do not scale out. A restart logs everyone out; players just log in again.
- On the free tier the server sleeps after ~15 min idle. The admin page pings `/api/ping` every 4 minutes while you're logged in, so open it a few minutes before the event and keep that tab open and the device awake.
- Optional env vars: `MAX_PLAYERS` (default 30), `ALLOWED_ORIGINS` (default `*`; set to your Render URL to lock down), `FIREBASE_PROJECT_ID`, `FIRESTORE_PLAYERS_COLLECTION` (default `players`).

## How it works

| Step | What happens |
|---|---|
| Admin logs in | `POST /api/auth/admin/login {username, password}` checked against `ADMIN_USERNAME`/`ADMIN_PASSWORD`, returns a random `adminToken` (12 h, kept in `sessionStorage`) |
| Admin manages accounts | `GET/POST /api/admin/accounts`, `POST /api/admin/accounts/{username}/password`, `DELETE /api/admin/accounts/{username}` (need `X-Admin-Token`) |
| Player logs in | `POST /api/auth/login {username, password}` checked against the BCrypt hash in Firestore, returns a random `playerToken`. Logging in again from another device signs out the older one |
| WebSocket | `/ws-buzzer`; STOMP `CONNECT` must carry `playerToken` or `adminToken`, otherwise refused |
| Buzz | `/app/buzz`; identity comes from the server-side session, never from the message; token re-checked each time |
| Kick | `/app/admin/kick` signs the player out and blocks that account until the next new game |
| End game | `/app/admin/end-game` signs everyone out and blocks logins until the admin presses **Start a new game** (`POST /api/admin/new-game`) |

Five wrong passwords for the same account (or for the admin) within 10 minutes lock that login for the rest of the 10 minutes.

Buzz order is the order messages arrive at the server (single inbound thread), so it includes network latency differences between phones.

Admin messages: `/app/admin/new-round`, `/lock`, `/kick`, `/end-game` (admin session only).
