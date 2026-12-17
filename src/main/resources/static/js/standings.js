(function () {
  'use strict';

  /*
   * Final standings reveal. The scorer opens /standings.html#t=<display token>&game=<id> after a game.
   * Every player gets a portrait card on a numbered podium block. The blocks stand side by side: the
   * winner's in the middle and tallest, then 2nd to the left, 3rd to the right, 4th further left, and so
   * on, each place one step lower. Each place (its block and card together) fades in, with a short
   * interval between places, starting with last place and climbing to the winner, who then gets a
   * spotlight and a confetti burst (no confetti when the device asks for reduced motion).
   * With &after=N it shows the standings after round N of a game that may still be on: same podium,
   * no spotlight or confetti (those are kept for the final standings).
   * Players with the same total share a rank, stand at the same height and come in together.
   */

  var $ = function (id) { return document.getElementById(id); };

  var FIRST_DELAY = 400;     // before the first place
  var STEP = 260;            // between places: a quick cascade from last place up to 1st

  function store(key, val) {
    try {
      if (val === null) sessionStorage.removeItem(key); else sessionStorage.setItem(key, val);
    } catch (e) { /* ignore */ }
  }
  function load(key) {
    try { return sessionStorage.getItem(key); } catch (e) { return null; }
  }

  // Keep the token and game for this tab (so a reload works) and clean the address bar.
  var hash = new URLSearchParams(window.location.hash.slice(1));
  if (hash.get('t')) {
    store('standingsToken', hash.get('t'));
    store('standingsGame', hash.get('game'));
    store('standingsAfter', hash.get('after'));   // a round number, or null for the final standings
    history.replaceState(null, '', window.location.pathname);
  }
  var token = load('standingsToken');
  var gameId = load('standingsGame');
  var afterRound = load('standingsAfter');
  var isFinal = !afterRound;

  var timers = [];
  var groups = [];   // banner elements grouped by rank, worst rank first
  var wakeLock = null;

  if (!token || !gameId) {
    noAccess('Final standings', 'Open this screen from the scorer page with the “Show final standings” button.');
  } else {
    fetchStandings();
  }

  function noAccess(title, text) {
    $('noAccessTitle').textContent = title;
    $('noAccessText').textContent = text;
    $('screen-stage').classList.add('hidden');
    $('screen-noaccess').classList.remove('hidden');
  }

  function fetchStandings() {
    var url = '/api/standings/' + encodeURIComponent(gameId) + (afterRound ? '?afterRound=' + encodeURIComponent(afterRound) : '');
    fetch(url, { headers: { 'X-Display-Token': token }, cache: 'no-store' })
      .then(function (res) {
        return res.json().catch(function () { return {}; }).then(function (body) {
          if (!res.ok) {
            if (res.status === 401) { store('standingsToken', null); store('standingsGame', null); }
            var title = res.status === 401 ? 'Link expired' : res.status === 409 ? (isFinal ? 'Game not finished' : 'Round not finished') : 'Standings';
            noAccess(title, body.error || ('Server error (' + res.status + ').'));
            return;
          }
          show(body);
        });
      }, function () {
        noAccess('Can’t reach the server', 'Check the connection and reload this page.');
      });
  }

  function show(data) {
    $('screen-stage').classList.remove('hidden');
    var title = isFinal ? 'Final standings' : 'Standings after round ' + data.afterRound;
    $('sbTitle').textContent = title;
    document.title = 'Quiz Buzzer - ' + title;
    $('sbMeta').textContent = isFinal
      ? data.rounds + ' round' + (data.rounds === 1 ? '' : 's') + ', ' + formatDate(data.endedAt)
      : 'Game in progress, ' + formatDate(data.endedAt);
    BuzzerKeepAlive.start();
    requestWakeLock();
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible') requestWakeLock();
    });
    build(data.entries || []);
    play();
  }

  // ------------------------------------------------------------ banners

  function build(entries) {
    var list = $('sbList');
    list.textContent = '';
    var n = Math.max(entries.length, 1);
    var ranks = entries.map(function (e) { return e.rank; })
      .filter(function (r, i, all) { return all.indexOf(r) === i; });   // distinct ranks, best first
    list.style.setProperty('--n', n);
    list.style.setProperty('--steps', Math.max(ranks.length - 1, 1));
    var mid = Math.floor(n / 2);   // podium slot of the winner (the list is in rank order)
    var left = mid - 1, right = mid + 1;
    var byRank = {};
    entries.forEach(function (e, i) {
      var li = document.createElement('li');
      li.className = 'sb-row' + (e.rank === 1 ? ' winner' : '');
      // 0 = middle, then alternate left / right going outwards (the DOM keeps rank order for screen readers)
      var slot;
      if (i === 0) slot = mid;
      else if ((i % 2 === 1 && left >= 0) || right >= n) slot = left--;
      else slot = right++;
      li.style.order = slot;
      li.style.setProperty('--lift', ranks.length - 1 - ranks.indexOf(e.rank));

      li.setAttribute('aria-label', ordinal(e.rank) + ' place: ' + e.name + ', ' + e.total + (e.total === 1 ? ' point' : ' points'));
      var card = document.createElement('div'); card.className = 'sb-card';
      var pic = avatarEl(e.photoUrl, e.name, 'avatar sb-avatar');
      var name = document.createElement('span'); name.className = 'sb-name'; name.textContent = e.name;
      var score = document.createElement('span'); score.className = 'sb-score';
      var total = document.createElement('span'); total.className = 'sb-total'; total.textContent = e.total;
      var unit = document.createElement('span'); unit.className = 'sb-unit'; unit.textContent = e.total === 1 ? 'point' : 'points';
      score.appendChild(total); score.appendChild(unit);

      card.appendChild(pic); card.appendChild(name); card.appendChild(score);
      var plinth = document.createElement('div'); plinth.className = 'sb-plinth';
      var num = document.createElement('span'); num.className = 'sb-num'; num.textContent = e.rank;
      num.setAttribute('aria-hidden', 'true');
      plinth.appendChild(num);
      li.appendChild(card); li.appendChild(plinth);
      list.appendChild(li);
      (byRank[e.rank] = byRank[e.rank] || []).push(li);
    });
    groups = Object.keys(byRank).map(Number).sort(function (a, b) { return b - a; })
      .map(function (r) { return { rank: r, rows: byRank[r] }; });
  }

  /** Reveals the banners from last place up to first. */
  function play() {
    timers.forEach(clearTimeout);
    timers = [];
    $('replayBtn').disabled = true;
    groups.forEach(function (g) { g.rows.forEach(function (li) { li.classList.remove('in', 'crowned'); }); });
    $('sbSpot').classList.remove('on');
    Confetti.stop();
    void $('sbList').offsetWidth; // restart the transitions on replay

    var at = FIRST_DELAY;
    groups.forEach(function (g, i) {
      if (i > 0) at += STEP;
      timers.push(setTimeout(function () {
        g.rows.forEach(function (li) { li.classList.add('in'); });
        if (g.rank === 1 && isFinal) {   // spotlight and confetti only for the final standings
          timers.push(setTimeout(function () {
            g.rows.forEach(function (li) { li.classList.add('crowned'); });
            placeSpot(g.rows);
            $('sbSpot').classList.add('on');
            Confetti.burst(g.rows.map(function (li) { return li.querySelector('.sb-card'); }));
          }, 700));
        }
      }, at));
    });
    timers.push(setTimeout(function () { $('replayBtn').disabled = false; }, at + 1600));
  }

  $('replayBtn').addEventListener('click', play);

  /** Points the spotlight at the winner (or the joint winners): a cone from the top of the screen down to their cards. */
  function placeSpot(rows) {
    var stage = $('screen-stage').getBoundingClientRect();
    var first = rows[0].querySelector('.sb-card').getBoundingClientRect();
    var last = rows[rows.length - 1].querySelector('.sb-card').getBoundingClientRect();
    var l = Math.min(first.left, last.left), r = Math.max(first.right, last.right);
    var w = (r - l) * 1.9;
    var spot = $('sbSpot');
    spot.style.left = (l + r) / 2 - w / 2 - stage.left + 'px';
    spot.style.width = w + 'px';
    spot.style.height = Math.max(first.bottom, last.bottom) - stage.top + 'px';
  }
  window.addEventListener('resize', function () {
    var winners = groups.length ? groups[groups.length - 1].rows : [];
    if (winners.length && $('sbSpot').classList.contains('on')) placeSpot(winners);
  });

  /** A one-off confetti burst from the winner's card, in the app's colours. */
  var Confetti = (function () {
    var COLOURS = ['#ffcf4a', '#fff3c4', '#f5f4ff', '#abaee6', '#27c98f', '#e5313b'];
    var canvas = $('sbConfetti');
    var ctx = canvas.getContext && canvas.getContext('2d');
    var bits = [];
    var frame = null;
    var last = 0;

    function reduced() {
      return window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    }

    function burst(cards) {
      stop();
      if (!ctx || reduced()) return;
      var dpr = Math.min(window.devicePixelRatio || 1, 2);
      var box = canvas.getBoundingClientRect();
      canvas.width = Math.round(box.width * dpr);
      canvas.height = Math.round(box.height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      var size = Math.max(6, Math.min(12, box.width / 140));
      cards.forEach(function (card) {
        var c = card.getBoundingClientRect();
        var count = Math.round(170 / cards.length);
        for (var i = 0; i < count; i++) {
          var angle = -Math.PI / 2 + (Math.random() - .5) * 1.9;     // mostly upwards, fanning out
          var speed = (0.55 + Math.random() * 0.75) * box.height * 1.25;
          bits.push({
            x: c.left - box.left + c.width * (.2 + Math.random() * .6),
            y: c.top - box.top + c.height * .15,
            vx: Math.cos(angle) * speed * .75,
            vy: Math.sin(angle) * speed,
            w: size * (.6 + Math.random() * .8), h: size * (.35 + Math.random() * .4),
            rot: Math.random() * Math.PI, spin: (Math.random() - .5) * 12,
            flip: Math.random() * Math.PI * 2, flipSpeed: 4 + Math.random() * 8,
            colour: COLOURS[(Math.random() * COLOURS.length) | 0],
            life: 0
          });
        }
      });
      last = performance.now();
      frame = requestAnimationFrame(tick);
    }

    function tick(now) {
      var dt = Math.min((now - last) / 1000, .05);
      last = now;
      var box = canvas.getBoundingClientRect();
      var g = box.height * 1.1;
      ctx.clearRect(0, 0, box.width, box.height);
      bits = bits.filter(function (b) { return b.y < box.height + 40 && b.life < 7; });
      bits.forEach(function (b) {
        b.life += dt;
        b.vy += g * dt;
        b.vx *= Math.pow(.35, dt);                       // air drag
        b.vy = Math.min(b.vy, box.height * .22);         // terminal velocity: a slow flutter down
        b.x += (b.vx + Math.sin(b.flip) * 30) * dt;
        b.y += b.vy * dt;
        b.rot += b.spin * dt;
        b.flip += b.flipSpeed * dt;
        ctx.save();
        ctx.translate(b.x, b.y);
        ctx.rotate(b.rot);
        ctx.scale(1, Math.cos(b.flip));
        ctx.globalAlpha = b.life > 5.5 ? Math.max(0, (7 - b.life) / 1.5) : 1;
        ctx.fillStyle = b.colour;
        ctx.fillRect(-b.w / 2, -b.h / 2, b.w, b.h);
        ctx.restore();
      });
      frame = bits.length ? requestAnimationFrame(tick) : null;
    }

    function stop() {
      if (frame) cancelAnimationFrame(frame);
      frame = null;
      bits = [];
      if (ctx) ctx.clearRect(0, 0, canvas.width, canvas.height);
    }

    return { burst: burst, stop: stop };
  })();
  document.addEventListener('keydown', function (ev) {
    if ((ev.key === 'r' || ev.key === 'R') && !$('replayBtn').disabled) play();
  });

  $('fullBtn').addEventListener('click', function () {
    if (document.fullscreenElement) {
      document.exitFullscreen();
    } else if (document.documentElement.requestFullscreen) {
      document.documentElement.requestFullscreen().catch(function () { /* ignore */ });
    }
  });
  document.addEventListener('fullscreenchange', function () {
    $('fullBtn').textContent = document.fullscreenElement ? '⛶ Exit full screen' : '⛶ Full screen';
  });

  // ---------------------------------------------------------------- helpers

  function avatarEl(url, name, cls) {
    var el;
    if (url) {
      el = document.createElement('img');
      el.src = url;
      el.alt = '';
    } else {
      el = document.createElement('span');
      var parts = String(name || '?').trim().split(/\s+/);
      el.textContent = ((parts[0] || '?').charAt(0) + (parts.length > 1 ? parts[parts.length - 1].charAt(0) : '')).toUpperCase();
      el.setAttribute('aria-hidden', 'true');
    }
    el.className = cls + (url ? '' : ' initials');
    return el;
  }

  function ordinal(n) {
    var s = ['th', 'st', 'nd', 'rd'];
    var v = n % 100;
    return n + (s[(v - 20) % 10] || s[v] || s[0]);
  }

  function formatDate(ms) {
    return new Date(ms).toLocaleDateString(undefined, { day: 'numeric', month: 'long', year: 'numeric' });
  }

  function requestWakeLock() {
    try {
      if ('wakeLock' in navigator && !wakeLock) {
        navigator.wakeLock.request('screen').then(function (lock) {
          wakeLock = lock;
          lock.addEventListener('release', function () { wakeLock = null; });
        }).catch(function () { /* ignore */ });
      }
    } catch (e) { /* ignore */ }
  }
})();
