# Quiz Buzzer

Quiz buzzer with player and admin logins. Spring Boot 3 (Java 17) + STOMP WebSocket backend that also serves a plain HTML/JS frontend (no build step). Player accounts are stored in **Firebase Firestore**.

- **Players:** open `/`, log in with the username and password the admin gave them, get a big buzz button.
- **Admin:** open `/`, press **Log in as admin**, enter the admin credentials, and you land on `/admin.html`. There you create player accounts, open/lock rounds, kick players and end the game.
- **Display screen:** on the admin page press **Open display screen** (or **Copy display link** to open it on another device, e.g. the projector laptop or a smart TV browser). It shows the four players' buzzers live: who pressed, their position, their reaction time from the moment you pressed *New question*, and how far behind first they were. The buzz order is only shown here, not on the players' phones or the admin page.
- **Scores:** each round runs from *New question* to *Lock buzzers* (a new question can't start until the current one is locked). After you lock, the admin page asks for that round's points, listing the players who buzzed first, in order. You can skip and fill them in later from **This game's scores** on the admin page. **End game & log everyone out** finishes the game. The **🏆 Scores** screen lists every game: open one to change any score, add a round by hand (e.g. a bonus round), remove rounds, or delete a finished game.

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

Games are stored in the `games` collection, one document per game (document id like `20261212-134500-ab12`): `status` (`in_progress` / `finished`), `startedAt` / `endedAt` (epoch ms), `players` (`username`, `displayName`), `rounds` (each with `number`, `startedAt`, `endedAt`, `buzzes` = who buzzed in order with reaction times, `scores` = username to points) and `totals`. A game is saved after every locked round and every score change, not only at the end, so the scores survive if the server restarts mid-competition (the game then shows as *In progress* on the Scores screen and can still be edited). A game with no rounds isn't saved.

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
- On the free tier the server sleeps after ~15 min without incoming requests. While the **admin page or the display screen** is open, it sends `POST /api/ping` every 10 minutes (retrying after 1 minute if a ping fails, and straight away when a sleeping laptop wakes up), so the server stays awake for the whole competition. Open one of them a few minutes before the event (the first request after a sleep takes ~1 minute) and keep it open with the device awake. The admin page shows *Keep-alive: on* while this is working.
- Optional env vars: `MAX_PLAYERS` (default 4, the display screen is laid out for 4), `ALLOWED_ORIGINS` (default `*`; set to your Render URL to lock down), `FIREBASE_PROJECT_ID`, `FIRESTORE_PLAYERS_COLLECTION` (default `players`), `FIRESTORE_GAMES_COLLECTION` (default `games`).

## How it works

| Step | What happens |
|---|---|
| Admin logs in | `POST /api/auth/admin/login {username, password}` checked against `ADMIN_USERNAME`/`ADMIN_PASSWORD`, returns a random `adminToken` (12 h, kept in `sessionStorage`) |
| Admin manages accounts | `GET/POST /api/admin/accounts`, `POST /api/admin/accounts/{username}/password`, `DELETE /api/admin/accounts/{username}` (need `X-Admin-Token`) |
| Player logs in | `POST /api/auth/login {username, password}` checked against the BCrypt hash in Firestore, returns a random `playerToken`. Logging in again from another device signs out the older one |
| WebSocket | `/ws-buzzer`; STOMP `CONNECT` must carry `playerToken` or `adminToken`, otherwise refused |
| Buzz | `/app/buzz` (players only); identity comes from the server-side session, never from the message; token re-checked each time. Each buzz records its reaction time (since *New question*) and its gap to the first buzz |
| Display screen | `POST /api/admin/display-token` (admin only) returns a **read-only** token; the admin page opens `/display.html#t=<token>`. STOMP `CONNECT` with `displayToken` can only watch the state, never send. Valid 12 h, and keeps working after the admin logs out |
| Kick | `/app/admin/kick` signs the player out and blocks that account until the next new game |
| Rounds | `/app/admin/new-round` opens a round (ignored while one is open), `/app/admin/lock` ends it and adds it, with the buzz order, to the game record, which is then saved to Firestore in the background |
| Scores | `GET /api/admin/game` (live game), `PUT /api/admin/game/rounds/{n}/scores {scores: {username: points}}`, `GET /api/admin/games`, `GET/PUT/DELETE /api/admin/games/{id}` (admin only). All Firestore writes run one at a time on a background thread, in order, so buzzes never wait for the database and an older copy can't overwrite a newer one |
| End game | `/app/admin/end-game` locks any open round, saves the game as *finished*, signs everyone out and blocks logins until the admin presses **Start a new game** (`POST /api/admin/new-game`) |

Five wrong passwords for the same account (or for the admin) within 10 minutes lock that login for the rest of the 10 minutes.

Buzz order is the order messages arrive at the server (single inbound thread), so it includes network latency differences between phones.

Admin messages: `/app/admin/new-round`, `/lock`, `/kick`, `/end-game` (admin session only).
