/*
 * Service worker for Quiz Buzzer.
 *
 * The game itself needs a live connection, so this only makes the app installable,
 * loads the screens instantly, and shows a friendly page when the phone is offline.
 *
 * Strategy: network first for every page and file (so a new deploy shows up immediately),
 * falling back to the cached copy when offline. API calls and the WebSocket are never cached.
 *
 * When you change any file in static/, bump CACHE_VERSION here AND the ?v= number on the
 * <script>/<link> tags in the .html pages (and in SHELL below), so phones fetch the new copies.
 */
const CACHE_VERSION = 'buzzer-v13';

const SHELL = [
  '/',
  '/index.html',
  '/admin.html',
  '/display.html',
  '/scores.html',
  '/scorer.html',
  '/standings.html',
  '/offline.html',
  '/manifest.json',
  '/css/style.css?v=13',
  '/js/player.js?v=13',
  '/js/admin.js?v=13',
  '/js/display.js?v=13',
  '/js/scores.js?v=13',
  '/js/scorer.js?v=13',
  '/js/standings.js?v=13',
  '/js/score-editor.js?v=13',
  '/js/admin-common.js?v=13',
  '/js/pwa.js?v=13',
  '/js/keepalive.js?v=13',
  '/js/stomp.umd.min.js?v=13',
  '/fonts/big-shoulders-display-latin-800-normal.woff2',
  '/fonts/big-shoulders-display-latin-900-normal.woff2',
  '/fonts/atkinson-hyperlegible-latin-400-normal.woff2',
  '/fonts/atkinson-hyperlegible-latin-700-normal.woff2',
  '/icons/icon-192.png',
  '/icons/icon-512.png',
  '/icons/favicon-32.png'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_VERSION)
      .then((cache) => cache.addAll(SHELL))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_VERSION).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;

  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  // live data: always straight to the server, never cached
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/ws-buzzer')) return;

  // Always ask the server (it answers a cheap 304 when nothing changed) instead of letting the
  // browser's own HTTP cache hand back an old copy of a page or script.
  event.respondWith(
    fetch(new Request(req.url, { cache: 'no-cache', credentials: 'same-origin' }))
      .then((res) => {
        if (res.ok && res.type === 'basic') {
          const copy = res.clone();
          caches.open(CACHE_VERSION).then((cache) => cache.put(req, copy));
        }
        return res;
      })
      .catch(() =>
        caches.match(req, { ignoreSearch: req.mode === 'navigate' }).then((cached) => {
          if (cached) return cached;
          if (req.mode === 'navigate') return caches.match('/offline.html');
          return Response.error();
        })
      )
  );
});
