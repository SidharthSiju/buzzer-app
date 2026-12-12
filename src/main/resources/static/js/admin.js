(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };

  function store(key, val) {
    try {
      if (val === null) sessionStorage.removeItem(key); else sessionStorage.setItem(key, val);
    } catch (e) { /* ignore */ }
  }
  function load(key) {
    try { return sessionStorage.getItem(key); } catch (e) { return null; }
  }

  var adminToken = load('adminToken');
  var client = null;
  var wakeLock = null;
  var lastQueueLength = 0;
  var game = null;               // the live game: players, rounds, scores (from /api/admin/game)
  var lastScoreVersion = null;   // from the state broadcast; changes when rounds/scores change
  var scorePromptPending = false; // this admin pressed "Lock buzzers": ask for that round's points
  var lastPlayerKey = null;
  var audioCtx = null;
  var seenPlayers = null;
  var justCreated = null; // username to slide into the account list

  // ------------------------------------------------------------------ startup

  if (!adminToken) {
    goToLogin();
  } else {
    api('GET', '/api/admin/session')
      .then(startDashboard)
      .catch(function () { goToLogin(); });
  }

  function goToLogin() {
    adminToken = null;
    store('adminToken', null);
    if (client) { client.deactivate(); client = null; }
    window.location.replace('/');
  }

  /** Admin REST call. 401 => back to the login page. */
  function api(method, url, data) {
    var opts = { method: method, headers: { 'X-Admin-Token': adminToken || '' } };
    if (data !== undefined) {
      opts.headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(data);
    }
    return fetch(url, opts).then(function (res) {
      return res.json().catch(function () { return {}; }).then(function (body) {
        if (res.status === 401) { goToLogin(); throw new Error('Admin login required.'); }
        if (!res.ok) throw new Error(body.error || ('Server error (' + res.status + ').'));
        return body;
      });
    }, function () {
      throw new Error('Cannot reach the server. Check your connection.');
    });
  }

  // --------------------------------------------------------------- dashboard

  function startDashboard() {
    $('screen-checking').classList.add('hidden');
    $('screen-dash').classList.remove('hidden');
    $('screen-dash').classList.add('enter-up');
    connect();
    startKeepAlive();
    requestWakeLock();
    loadAccounts();
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible' && adminToken) requestWakeLock();
    });
  }

  function connect() {
    if (client) return;
    var proto = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
    client = new StompJs.Client({
      brokerURL: proto + window.location.host + '/ws-buzzer',
      connectHeaders: { adminToken: adminToken },
      reconnectDelay: 2000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000
    });
    client.onConnect = function () {
      setConn('Connected', 'live');
      client.subscribe('/topic/state', function (m) { render(JSON.parse(m.body)); });
      client.subscribe('/app/state', function (m) { render(JSON.parse(m.body)); });
    };
    client.onWebSocketClose = function () { if (adminToken) setConn('Reconnecting…', 'locked'); };
    client.onStompError = function (frame) {
      var msg = (frame.headers && frame.headers.message) || '';
      if (/unauthorized/i.test(msg)) { goToLogin(); return; } // admin session expired
      setConn('Connection refused', 'locked');
    };
    client.activate();
  }

  function send(dest, body) {
    if (!client || !client.connected) return;
    client.publish(body ? { destination: dest, body: JSON.stringify(body) } : { destination: dest });
  }

  $('newRoundBtn').addEventListener('click', function () { initAudio(); send('/app/admin/new-round'); });
  $('lockBtn').addEventListener('click', function () {
    scorePromptPending = true; // once the lock comes back, the score dialog opens for this round
    send('/app/admin/lock');
  });
  $('endBtn').addEventListener('click', function () {
    if (confirm('End the game and log everyone out? Players can log in again once you start a new game.')) {
      send('/app/admin/end-game');
    }
  });
  $('newGameBtn').addEventListener('click', function () {
    api('POST', '/api/admin/new-game').catch(function (err) { alert(err.message); });
  });

  // ------------------------------------------------------------ display screen

  /** Gets a read-only display token; the display page can watch the game but not change it. */
  function displayUrl() {
    return api('POST', '/api/admin/display-token').then(function (b) {
      return window.location.origin + '/display.html#t=' + encodeURIComponent(b.displayToken);
    });
  }

  $('displayBtn').addEventListener('click', function () {
    // open the window right away (inside the click) so pop-up blockers allow it, then point it at the display
    var win = window.open('about:blank', 'buzzer-display');
    displayUrl().then(function (url) {
      if (win && !win.closed) win.location.href = url; else window.location.href = url;
    }).catch(function (err) {
      if (win && !win.closed) win.close();
      alert(err.message);
    });
  });

  $('copyDisplayBtn').addEventListener('click', function () {
    var btn = $('copyDisplayBtn');
    displayUrl().then(function (url) {
      return navigator.clipboard.writeText(url).then(function () {
        btn.textContent = 'Link copied';
        setTimeout(function () { btn.textContent = 'Copy display link'; }, 2000);
      }, function () {
        prompt('Copy this link and open it on the display device:', url);
      });
    }).catch(function (err) { alert(err.message); });
  });

  $('logoutBtn').addEventListener('click', function () {
    var t = adminToken;
    stopKeepAlive();
    releaseWakeLock();
    fetch('/api/auth/admin/logout', { method: 'POST', headers: { 'X-Admin-Token': t || '' } })
      .catch(function () { /* ignore */ })
      .then(goToLogin);
  });

  // ---------------------------------------------------------- player accounts

  $('genPwBtn').addEventListener('click', function () {
    $('newPassword').value = randomPassword();
  });

  $('addForm').addEventListener('submit', function (ev) {
    ev.preventDefault();
    var username = $('newUsername').value.trim();
    var displayName = $('newDisplayName').value.trim();
    var password = $('newPassword').value;
    $('addError').textContent = '';
    $('addOk').textContent = '';
    $('addBtn').disabled = true;
    api('POST', '/api/admin/accounts', { username: username, displayName: displayName, password: password })
      .then(function (acc) {
        $('addOk').textContent = 'Created "' + acc.username + '" with password: ' + password + '  (note it down now)';
        justCreated = acc.username;
        $('newUsername').value = '';
        $('newDisplayName').value = '';
        $('newPassword').value = '';
        loadAccounts();
      })
      .catch(function (err) { $('addError').textContent = err.message; })
      .then(function () { $('addBtn').disabled = false; });
  });

  function loadAccounts() {
    api('GET', '/api/admin/accounts')
      .then(function (list) { $('accountError').textContent = ''; renderAccounts(list); })
      .catch(function (err) { $('accountError').textContent = err.message; });
  }

  function renderAccounts(list) {
    var box = $('accountList');
    box.textContent = '';
    $('accountCount').textContent = list.length;
    $('accountEmpty').classList.toggle('hidden', list.length > 0);
    list.forEach(function (a) {
      var row = document.createElement('div'); row.className = 'account';
      if (a.username === justCreated) row.classList.add('arrive');

      var who = document.createElement('div'); who.className = 'who';
      var dot = document.createElement('span'); dot.className = 'dot' + (a.online ? ' on' : '');
      dot.title = a.online ? 'In the game now' : 'Not logged in';
      var name = document.createElement('strong'); name.textContent = a.displayName;
      var user = document.createElement('span'); user.className = 'muted'; user.textContent = '@' + a.username;
      who.appendChild(dot); who.appendChild(name); who.appendChild(user);

      var reset = document.createElement('button'); reset.className = 'small'; reset.textContent = 'Reset password';
      reset.addEventListener('click', function () {
        var pw = prompt('New password for ' + a.username + ' (at least 6 characters):', randomPassword());
        if (pw === null) return;
        api('POST', '/api/admin/accounts/' + encodeURIComponent(a.username) + '/password', { password: pw })
          .then(function () { alert('Password for "' + a.username + '" is now: ' + pw); })
          .catch(function (err) { alert(err.message); });
      });

      var del = document.createElement('button'); del.className = 'small danger'; del.textContent = 'Delete';
      del.addEventListener('click', function () {
        if (!confirm('Delete the account "' + a.username + '"? They will be logged out of the game.')) return;
        api('DELETE', '/api/admin/accounts/' + encodeURIComponent(a.username))
          .then(loadAccounts)
          .catch(function (err) { alert(err.message); });
      });

      row.appendChild(who); row.appendChild(reset); row.appendChild(del);
      box.appendChild(row);
    });
    justCreated = null;
  }

  function randomPassword() {
    var chars = 'abcdefghjkmnpqrstuvwxyz23456789';
    var out = '';
    var bytes = new Uint8Array(8);
    (window.crypto || window.msCrypto).getRandomValues(bytes);
    for (var i = 0; i < bytes.length; i++) out += chars.charAt(bytes[i] % chars.length);
    return out;
  }

  // ------------------------------------------------------------------ scores

  function loadGame() {
    return api('GET', '/api/admin/game')
      .then(function (g) { game = g; $('liveScoresError').textContent = ''; renderLiveScores(); })
      .catch(function (err) { $('liveScoresError').textContent = err.message; });
  }

  function playerName(username) {
    var p = game && game.players.filter(function (x) { return x.username === username; })[0];
    return p ? p.displayName : username;
  }

  /** The running score table: one row per question, one column per player, totals at the bottom. */
  function renderLiveScores() {
    var table = $('liveScores');
    table.textContent = '';
    var has = game && game.rounds.length > 0;
    table.classList.toggle('hidden', !has);
    $('liveScoresEmpty').classList.toggle('hidden', has);
    if (!has) return;

    var head = table.createTHead().insertRow();
    addCell(head, 'th', 'Question');
    game.players.forEach(function (p) { addCell(head, 'th', p.displayName).className = 'num'; });
    addCell(head, 'th', '');

    var body = table.createTBody();
    game.rounds.forEach(function (r) {
      var row = body.insertRow();
      addCell(row, 'th', 'Q' + r.number).scope = 'row';
      var scored = Object.keys(r.scores).length > 0;
      game.players.forEach(function (p) {
        var c = addCell(row, 'td', scored ? String(r.scores[p.username] || 0) : '–');
        c.className = 'num' + (scored ? '' : ' unscored');
      });
      var actions = addCell(row, 'td', '');
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'small' + (scored ? '' : ' primary');
      btn.textContent = scored ? 'Edit' : 'Add points';
      btn.addEventListener('click', function () { openScoreDialog(r.number); });
      actions.appendChild(btn);
    });

    var foot = table.createTFoot().insertRow();
    addCell(foot, 'th', 'Total');
    var best = Math.max.apply(null, game.players.map(function (p) { return game.totals[p.username] || 0; }));
    game.players.forEach(function (p) {
      var t = game.totals[p.username] || 0;
      addCell(foot, 'td', String(t)).className = 'num' + (t === best && t > 0 ? ' leader' : '');
    });
    addCell(foot, 'td', '');
  }

  function addCell(row, tag, text) {
    var c = document.createElement(tag);
    c.textContent = text;
    row.appendChild(c);
    return c;
  }

  function ordinal(n) {
    var s = ['th', 'st', 'nd', 'rd'], v = n % 100;
    return n + (s[(v - 20) % 10] || s[v] || s[0]);
  }

  var dialogRound = 0;

  /** Points for one question. Players who buzzed are listed first, in buzz order. */
  function openScoreDialog(number) {
    if (!game || !game.rounds[number - 1]) return;
    var round = game.rounds[number - 1];
    dialogRound = number;
    $('scoreDialogTitle').textContent = 'Question ' + number + ' scores';
    $('scoreDialogSub').textContent = round.buzzes.length
      ? 'Players who buzzed are listed first, in the order they pressed.'
      : 'Nobody buzzed on this question.';
    $('scoreError').textContent = '';

    var byUser = {};
    round.buzzes.forEach(function (b) { byUser[b.username] = b; });
    var order = round.buzzes.map(function (b) { return b.username; })
      .filter(function (u) { return game.players.some(function (p) { return p.username === u; }); });
    game.players.forEach(function (p) { if (order.indexOf(p.username) < 0) order.push(p.username); });

    var box = $('scoreRows');
    box.textContent = '';
    order.forEach(function (username, i) {
      var b = byUser[username];
      var row = document.createElement('div'); row.className = 'score-row' + (b && b.rank === 1 ? ' first' : '');

      var who = document.createElement('div'); who.className = 'who';
      var name = document.createElement('strong'); name.textContent = playerName(username);
      var buzz = document.createElement('span'); buzz.className = 'buzz-chip' + (b ? '' : ' none');
      buzz.textContent = b ? ordinal(b.rank) + ' to buzz, ' + (b.reactionMs / 1000).toFixed(2) + ' s' : 'No buzz';
      who.appendChild(name); who.appendChild(buzz);

      var stepper = document.createElement('div'); stepper.className = 'stepper';
      var minus = document.createElement('button'); minus.type = 'button'; minus.textContent = '−';
      minus.setAttribute('aria-label', 'One point less for ' + playerName(username));
      var input = document.createElement('input');
      input.type = 'number'; input.inputMode = 'numeric'; input.step = '1'; input.placeholder = '0';
      input.dataset.username = username;
      input.setAttribute('aria-label', 'Points for ' + playerName(username));
      if (round.scores[username] !== undefined) input.value = round.scores[username];
      var plus = document.createElement('button'); plus.type = 'button'; plus.textContent = '+';
      plus.setAttribute('aria-label', 'One point more for ' + playerName(username));
      minus.addEventListener('click', function () { input.value = (parseInt(input.value, 10) || 0) - 1; });
      plus.addEventListener('click', function () { input.value = (parseInt(input.value, 10) || 0) + 1; });
      stepper.appendChild(minus); stepper.appendChild(input); stepper.appendChild(plus);

      row.appendChild(who); row.appendChild(stepper);
      box.appendChild(row);
      if (i === 0) setTimeout(function () { input.focus(); input.select(); }, 50);
    });

    var dlg = $('scoreDialog');
    if (!dlg.open) dlg.showModal();
  }

  $('scoreSkipBtn').addEventListener('click', function () { $('scoreDialog').close(); });

  $('scoreForm').addEventListener('submit', function (ev) {
    ev.preventDefault();
    var scores = {};
    var bad = false;
    Array.prototype.forEach.call($('scoreRows').querySelectorAll('input'), function (inp) {
      var v = inp.value.trim();
      if (v !== '' && !/^-?\d+$/.test(v)) bad = true;
      scores[inp.dataset.username] = v === '' ? 0 : parseInt(v, 10);
    });
    if (bad) { $('scoreError').textContent = 'Points must be whole numbers (negative is fine).'; return; }

    $('scoreSaveBtn').disabled = true;
    api('PUT', '/api/admin/game/rounds/' + dialogRound + '/scores', { scores: scores })
      .then(function (g) {
        game = g;
        renderLiveScores();
        $('scoreDialog').close();
      })
      .catch(function (err) { $('scoreError').textContent = err.message; })
      .then(function () { $('scoreSaveBtn').disabled = false; });
  });

  // ------------------------------------------------------------------ render

  function render(state) {
    $('roundStatus').textContent = state.sessionEnded ? 'Game ended' : (state.roundActive ? 'Buzzers open' : 'Buzzers locked');
    $('roundStatus').className = 'status ' + (state.sessionEnded ? '' : (state.roundActive ? 'live' : 'locked'));

    $('endedCard').classList.toggle('hidden', !state.sessionEnded);
    // a round ends with "Lock buzzers": no new question until the current one is locked
    $('newRoundBtn').disabled = state.sessionEnded || state.roundActive;
    $('roundTitle').textContent = state.round === 0 ? 'No question yet'
      : 'Question ' + state.round + (state.roundActive ? ' is open' : ' is locked');

    if (state.scoreVersion !== lastScoreVersion) {
      lastScoreVersion = state.scoreVersion;
      var promptFor = scorePromptPending && !state.roundActive && state.round > 0 ? state.round : 0;
      if (promptFor) scorePromptPending = false;
      loadGame().then(function () { if (promptFor) openScoreDialog(promptFor); });
    }
    $('lockBtn').disabled = state.sessionEnded || !state.roundActive;
    $('endBtn').disabled = state.sessionEnded;

    // the buzz order is shown on the display screen; here we only beep on the first buzz
    if (lastQueueLength === 0 && state.queue.length > 0) beep();
    lastQueueLength = state.queue.length;

    // players in the game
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
    if (lastPlayerKey !== null && key !== lastPlayerKey) loadAccounts();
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

  function releaseWakeLock() {
    try { if (wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) { /* ignore */ }
  }

  // -------------------------------------------------------------------- sound

  function initAudio() {
    try {
      if (!audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)();
      if (audioCtx.state === 'suspended') audioCtx.resume();
    } catch (e) { /* ignore */ }
  }

  function beep() {
    if (!audioCtx) return;
    try {
      var osc = audioCtx.createOscillator();
      var gain = audioCtx.createGain();
      osc.type = 'square';
      osc.frequency.value = 880;
      gain.gain.setValueAtTime(0.15, audioCtx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.0001, audioCtx.currentTime + 0.3);
      osc.connect(gain); gain.connect(audioCtx.destination);
      osc.start(); osc.stop(audioCtx.currentTime + 0.3);
    } catch (e) { /* ignore */ }
  }
})();
