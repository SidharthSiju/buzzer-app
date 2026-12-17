# Quiz Buzzer

Quiz buzzer with player and admin logins. Spring Boot 3 (Java 17) + STOMP WebSocket backend that also serves a plain HTML/JS frontend (no build step). Player accounts are stored in **Firebase Firestore**.

- **Players:** open `/`, log in with the username and password the admin gave them, get a big buzz button.
- **Two admins**, each with their own login (both use **Log in as admin** on `/`; your credentials decide which page opens):
  - **Buzzer admin** (`/admin.html`): opens and locks questions, kicks players, ends the buzzer game.
  - **Scorer admin** (`/scorer.html`): keeps the scores. Completely independent of the buzzers: locking the buzzers never asks for points, and scoring never touches the buzzers.
  - Only the **buzzer admin** creates and manages player accounts (including their profile photos). Both admins can open the display screen; the scorer just picks players from the existing accounts.
- **Display screen:** on the admin page press **Open display screen** (or **Copy display link** to open it on another device, e.g. the projector laptop or a smart TV browser). It shows the four players' buzzers live: who pressed, their position, their reaction time from the moment you pressed *New question*, and how far behind first they were. The buzz order is only shown here, not on the players' phones or the admin page.
- **Scoring:** the scorer starts a game by ticking the players taking part (players logged in to the buzzer are pre-ticked). A game has rounds, each round has its own questions: the scorer types each player's points per question (Enter moves down and adds the next question; negative points are fine). **Finish round** shows that round's totals, **+ Start round N** begins the next one, and **Finish game** works out the final totals, saves the game as finished. The standings podium (after any finished round, or the final standings with spotlight and confetti) opens from the scorer page, and the buzzer admin gets the same **Standings after round N** / **Final standings** buttons next to the display button. Points save automatically as you type. **🏆 Score history** lists every game: change any point, add or remove questions and rounds, or delete a finished game.

## Run locally

```bash
BUZZER_ADMIN_PASSWORD=buzzpass SCORER_ADMIN_PASSWORD=scorepass mvn spring-boot:run   # or set them in Eclipse's run configuration
```

Open http://localhost:8080, press **Log in as admin**, and log in as `admin` / `buzzpass` (buzzer admin) or `scorer` / `scorepass` (scorer admin). Create a few player accounts, then log in as those players in other browser windows (or private windows: each tab keeps its own login).

Without Firebase credentials the app keeps player accounts **in memory** (fine for testing, wiped on restart). To test against Firestore locally, also set `GOOGLE_APPLICATION_CREDENTIALS=path/to/service-account.json`.

If you don't set an admin password, the app generates a random one at startup and prints it in the log.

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

**Profile photos** are stored in Firestore too, in the `avatars` collection (one document per player, document id = username, field `image` = the photo as bytes). Each photo is cropped to a square and shrunk to a 256x256 JPEG of roughly 15-30 KB: first in the browser, so phones don't upload 5 MB camera shots, and then again on the server, which checks it really is a JPEG/PNG, re-encodes it and drops hidden metadata such as GPS location. The player document only keeps a `photoVersion` timestamp. Why Firestore and not somewhere else:
- **Cloud Storage for Firebase** now requires the paid Blaze plan (even for its free allowance), and needs a separate bucket, rules and SDK.
- **Render's disk** is wiped on every deploy and restart (free web services have no persistent disk).
- **Firestore** is already set up, a 256px JPEG is far below its 1 MiB document limit, and with photos served once and then cached by browsers, a few dozen players stay well inside the free quota.


Scoring games are stored in the `games` collection, one document per game (document id like `20261212-134500-ab12`): `status` (`in_progress` / `finished`), `startedAt` / `endedAt` (epoch ms), `players` (`username`, `displayName`), `rounds` (each with `number`, `finished`, `questions` = list of `{number, scores: username to points}`, and the round `totals`) and the game `totals`. Every change is saved straight away, so the scores survive a server restart; an unfinished game is picked up again on the scorer page after a restart. A game finished without a single question isn't kept. Games saved by the earlier version (one score list per round) still open, as rounds with a single question.

## Deploy on Render

1. Push this folder to a GitHub repo.
2. Render: New > Web Service > pick the repo > Runtime: **Docker** (uses the included Dockerfile).
3. Environment variables:

| Variable | Value |
|---|---|
| `BUZZER_ADMIN_USERNAME` | buzzer admin login name (default `admin`; the older `ADMIN_USERNAME` still works) |
| `BUZZER_ADMIN_PASSWORD` | a long random password (**required**; the older `ADMIN_PASSWORD` still works) |
| `SCORER_ADMIN_USERNAME` | scorer admin login name (default `scorer`; must differ from the buzzer admin's) |
| `SCORER_ADMIN_PASSWORD` | a long random password (**required**) |
| `FIREBASE_SERVICE_ACCOUNT` | the **entire contents** of the service-account JSON file (raw JSON or base64) |
| `ACCOUNT_STORE` | `firestore`, so the app refuses to start rather than silently using memory if the key is missing |

4. Deploy and open `https://<your-app>.onrender.com`.

Notes:
- **Run a single instance.** Accounts are in Firestore, but the live game (who is logged in, buzz order) is in memory, so do not scale out. A restart logs everyone out; players just log in again.
- On the free tier the server sleeps after ~15 min without incoming requests. While the **admin page or the display screen** is open, it sends `POST /api/ping` every 10 minutes (retrying after 1 minute if a ping fails, and straight away when a sleeping laptop wakes up), so the server stays awake for the whole competition. Open one of them a few minutes before the event (the first request after a sleep takes ~1 minute) and keep it open with the device awake. The admin page shows *Keep-alive: on* while this is working.
- Optional env vars: `MAX_PLAYERS` (default 4, the display screen is laid out for 4), `ALLOWED_ORIGINS` (default `*`; set to your Render URL to lock down), `FIREBASE_PROJECT_ID`, `FIRESTORE_PLAYERS_COLLECTION` (default `players`), `FIRESTORE_GAMES_COLLECTION` (default `games`), `FIRESTORE_AVATARS_COLLECTION` (default `avatars`).

## How it works

| Step | What happens |
|---|---|
| Admin logs in | `POST /api/auth/admin/login {username, password}` checked against the buzzer and scorer admin credentials, returns `{adminToken, role}` (`buzzer` or `scorer`; 12 h, kept in `sessionStorage`). Only the buzzer admin can connect to the buzzer WebSocket controls |
| Admin manages accounts | `GET/POST /api/admin/accounts` (`photo`: optional data URL), `POST /api/admin/accounts/{username}/password`, `PUT/DELETE /api/admin/accounts/{username}/photo`, `DELETE /api/admin/accounts/{username}` (buzzer admin only, needs `X-Admin-Token`). The scorer reads the player list from `GET /api/scorer/players` |
| Profile photos | `GET /api/avatars/{username}?v={version}`: public (an `<img>` can't send a login token), cached by browsers for a year because a changed photo gets a new `v` |
| Player logs in | `POST /api/auth/login {username, password}` checked against the BCrypt hash in Firestore, returns a random `playerToken`. Logging in again from another device signs out the older one |
| WebSocket | `/ws-buzzer`; STOMP `CONNECT` must carry `playerToken` or `adminToken`, otherwise refused |
| Buzz | `/app/buzz` (players only); identity comes from the server-side session, never from the message; token re-checked each time. Each buzz records its reaction time (since *New question*) and its gap to the first buzz |
| Display screen | `POST /api/admin/display-token` (admin only) returns a **read-only** token; the admin page opens `/display.html#t=<token>`. STOMP `CONNECT` with `displayToken` can only watch the state, never send. Valid 12 h, and keeps working after the admin logs out |
| Kick | `/app/admin/kick` signs the player out and blocks that account until the next new game |
| Questions | `/app/admin/new-round` opens a question (ignored while one is open), `/app/admin/lock` locks it (buzzer admin only) |
| Scoring | `GET/POST/PUT /api/scorer/game` (current game / start with `{players}` / save `{rounds: [{finished, questions: [{scores}]}]}`), `POST /api/scorer/game/finish`, `POST /api/scorer/display {show}`, `GET /api/scorer/games`, `GET/PUT/DELETE /api/scorer/games/{id}` (scorer admin only). Firestore writes run one at a time on a background thread, in order, so an older copy can't overwrite a newer one |
| Final standings reveal | The scorer's **Show final standings** button (scorer page after a game, and score history) opens `/standings.html#t=<display token>&game=<id>`. It reads `GET /api/standings/{id}` (display token or scorer login; finished games only) and fades the banners in from last place up to the winner. **Replay** (or the R key) plays it again |
| Standings after a round | While a game is on, the scorer's **Standings after round N** button (shown once a round is finished) opens the same podium with `&after=N`, read from `GET /api/standings/{id}?afterRound=N` (totals over rounds 1 to N). No spotlight or confetti: those are only for the final standings |
| Buzzer colours and sound | Buzzers are red while open and turn yellow the moment they're pressed (on the phone and on the display screen). The display screen plays a buzzer sound for every buzz; it's the only device that makes a sound. Browsers need one click on the display page first (the sound button asks for it) |
| End game | `/app/admin/end-game` signs everyone out of the buzzer and blocks logins until the buzzer admin presses **Start a new game** (`POST /api/admin/new-game`). It doesn't affect scoring |

Five wrong passwords for the same account (or for the admin) within 10 minutes lock that login for the rest of the 10 minutes.

Buzz order is the order messages arrive at the server (single inbound thread), so it includes network latency differences between phones.

Admin messages: `/app/admin/new-round`, `/lock`, `/kick`, `/end-game` (admin session only).
