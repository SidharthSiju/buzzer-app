(function () {
  'use strict';

  /*
   * Buzzer admin page: opens and locks questions, kicks players, ends the buzzer game.
   * Scoring is done separately by the scorer admin (scorer.html). Player accounts and the
   * display screen buttons come from admin-common.js (both admins have them).
   */

  var $ = function (id) { return document.getElementById(id); };
  var A = window.AdminCommon;

  var client = null;
  var wakeLock = null;
  var lastPlayerKey = null;
  var seenPlayers = null;
  var accounts = null;

  // ------------------------------------------------------------------ startup

  A.requireRole('buzzer').then(startDashboard, function () { /* redirected */ });

  function startDashboard() {
    $('screen-checking').classList.add('hidden');
    $('screen-dash').classList.remove('hidden');
    $('screen-dash').classList.add('enter-up');
    accounts = A.initAccounts();
    accounts.reload();
    A.initDisplayButtons();
    initStandingsButtons();
    A.initLogout(function () {
      clearInterval(standingsTimer);
      stopKeepAlive();
      releaseWakeLock();
      if (client) { client.deactivate(); client = null; }
    });
    connect();
    startKeepAlive();
    requestWakeLock();
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible' && A.token()) requestWakeLock();
    });
  }

  function connect() {
    if (client) return;
    var proto = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
    client = new StompJs.Client({
      brokerURL: proto + window.location.host + '/ws-buzzer',
      connectHeaders: { adminToken: A.token() },
      reconnectDelay: 2000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000
    });
    client.onConnect = function () {
      setConn('Connected', 'live');
      client.subscribe('/topic/state', function (m) { render(JSON.parse(m.body)); });
      client.subscribe('/app/state', function (m) { render(JSON.parse(m.body)); });
    };
    client.onWebSocketClose = function () { if (A.token()) setConn('Reconnecting…', 'locked'); };
    client.onStompError = function (frame) {
      var msg = (frame.headers && frame.headers.message) || '';
      if (/unauthorized/i.test(msg)) { A.goToLogin(); return; } // admin session expired
      setConn('Connection refused', 'locked');
    };
    client.activate();
  }

  function send(dest, body) {
    if (!client || !client.connected) return;
    client.publish(body ? { destination: dest, body: JSON.stringify(body) } : { destination: dest });
  }

  $('newRoundBtn').addEventListener('click', function () { send('/app/admin/new-round'); });
  $('lockBtn').addEventListener('click', function () { send('/app/admin/lock'); });
  $('endBtn').addEventListener('click', function () {
    if (confirm('End the buzzer game and log everyone out? Players can log in again once you start a new game.')) {
      send('/app/admin/end-game');
    }
  });
  $('newGameBtn').addEventListener('click', function () {
    A.api('POST', '/api/admin/new-game').catch(function (err) { alert(err.message); });
  });

  // ------------------------------------------------------------------ render

  function render(state) {
    $('roundStatus').textContent = state.sessionEnded ? 'Game ended' : (state.roundActive ? 'Buzzers open' : 'Buzzers locked');
    $('roundStatus').className = 'status ' + (state.sessionEnded ? '' : (state.roundActive ? 'live' : 'locked'));

    $('endedCard').classList.toggle('hidden', !state.sessionEnded);
    // "New question" can be pressed any time, even while a question is open (it moves on to the next one)
    $('newRoundBtn').disabled = state.sessionEnded;
    $('lockBtn').disabled = state.sessionEnded || !state.roundActive;
    $('endBtn').disabled = state.sessionEnded;
    $('roundTitle').textContent = state.round === 0 ? 'No question yet'
      : 'Question ' + state.round + (state.roundActive ? ' is open' : ' is locked');

    // the buzz order and the buzzer sound are on the display screen only

    // players logged in to the buzzer
    var pl = $('playerList');
    pl.textContent = '';
    $('playerCount').textContent = state.players.length;
    $('playerEmpty').classList.toggle('hidden', state.players.length > 0);
    var playersNow = {};
    state.players.forEach(function (p) {
      var chip = document.createElement('span'); chip.className = 'chip';
      if (seenPlayers && !seenPlayers[p.playerId]) chip.classList.add('arrive');
      playersNow[p.playerId] = true;
      var n = document.createElement('span'); n.textContent = p.playerName;
      var kick = document.createElement('button'); kick.textContent = '✕';
      kick.title = 'Remove ' + p.playerName + ' from this game';
      kick.setAttribute('aria-label', 'Remove ' + p.playerName);
      kick.addEventListener('click', function () {
        if (confirm('Remove ' + p.playerName + ' from the game? They can\'t log back in until you start a new game.')) {
          send('/app/admin/kick', { playerId: p.playerId });
        }
      });
      chip.appendChild(n); chip.appendChild(kick);
      pl.appendChild(chip);
    });
    seenPlayers = playersNow;

    // refresh the online dots in the account list when the set of players changes
    var key = state.players.map(function (p) { return p.playerId; }).join(',');
    if (lastPlayerKey !== null && key !== lastPlayerKey && accounts) accounts.reload();
    lastPlayerKey = key;
  }

  function setConn(text, cls) {
    var el = $('connStatus');
    el.textContent = text;
    el.className = 'status' + (cls ? ' ' + cls : '');
  }

  // --------------------------------------------------------------- keep-alive

  /** POSTs /api/ping every 10 min (see keepalive.js) so Render doesn't put the server to sleep. */
  function startKeepAlive() {
    BuzzerKeepAlive.start(function (ok) {
      $('keepAlive').textContent = ok ? 'Keep-alive: on' : 'Keep-alive: retrying';
      $('keepAlive').className = 'status ' + (ok ? 'live' : 'locked');
    });
  }

  function stopKeepAlive() {
    BuzzerKeepAlive.stop();
    $('keepAlive').textContent = 'Keep-alive: off';
    $('keepAlive').className = 'status';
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

  // -------------------------------------------------- the scorer's standings

  /*
   * "Standings after round N" (while the scorer's game is on and a round is finished) and
   * "Final standings" (once the scorer finishes the game) open the same podium pages as on the
   * scorer page. Which ones are available is checked every 15 seconds and when this tab is shown.
   */
  var standingsTimer = null;
  var standings = {};   // last answer from /api/standings/status

  function initStandingsButtons() {
    refreshStandings();
    standingsTimer = setInterval(refreshStandings, 15000);
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible' && A.token()) refreshStandings();
    });
    $('roundStandingsBtn').addEventListener('click', function () {
      if (standings.gameId && standings.afterRound) A.openStandings(standings.gameId, standings.afterRound);
    });
    $('finalStandingsBtn').addEventListener('click', function () {
      if (standings.gameId && standings['final']) A.openStandings(standings.gameId);
    });
  }

  function refreshStandings() {
    if (!A.token() || document.visibilityState === 'hidden') return;
    A.api('GET', '/api/standings/status').then(function (s) {
      standings = s || {};
      var isFinal = !!standings['final'];
      var round = !isFinal && standings.afterRound > 0;
      $('finalStandingsBtn').classList.toggle('hidden', !standings.gameId || !isFinal);
      $('roundStandingsBtn').classList.toggle('hidden', !standings.gameId || !round);
      if (round) $('roundStandingsBtn').textContent = '📊 Standings after round ' + standings.afterRound;
    }, function () { /* keep the buttons as they were; try again next time */ });
  }

  function releaseWakeLock() {
    try { if (wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) { /* ignore */ }
  }
})();
