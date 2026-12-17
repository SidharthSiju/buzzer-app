(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var screens = ['login', 'admin-login', 'game', 'ended'];

  var ENTER = ['enter-fwd', 'enter-back', 'enter-up'];

  /** Shows one screen. dir ('fwd' | 'back' | 'up') slides it in from that side. */
  function show(name, dir) {
    screens.forEach(function (s) {
      $('screen-' + s).classList.toggle('hidden', s !== name);
    });
    var el = $('screen-' + name);
    ENTER.forEach(function (c) { el.classList.remove(c); });
    if (dir) {
      void el.offsetWidth; // restart the animation if the same screen slides in again
      el.classList.add('enter-' + dir);
    }
  }

  // sessionStorage can throw (private mode etc.), so wrap it
  function store(key, val) {
    try {
      if (val === null) sessionStorage.removeItem(key); else sessionStorage.setItem(key, val);
    } catch (e) { /* ignore */ }
  }
  function load(key) {
    try { return sessionStorage.getItem(key); } catch (e) { return null; }
  }

  var token = load('playerToken');
  var myId = load('playerId');
  var myName = load('playerName');
  var client = null;
  var pending = false;      // buzz sent, waiting for the server's answer
  var wakeLock = null;

  // ------------------------------------------------------------------ startup

  if (load('adminToken')) {
    window.location.replace(adminPage(load('adminRole')));   // admin already logged in on this tab
  } else if (token) {
    startGame();
  } else {
    show('login'); // first load: the marquee bulbs are the entrance
  }

  /** The buzzer admin and the scorer admin each have their own page. */
  function adminPage(role) {
    return role === 'scorer' ? '/scorer.html' : '/admin.html';
  }

  function showLogin(dir) {
    $('loginError').textContent = '';
    $('passwordInput').value = '';
    show('login', typeof dir === 'string' ? dir : 'back');
    $('usernameInput').focus();
  }

  // ------------------------------------------------------------ shared helper

  /** POST JSON; resolves with the body, rejects with a readable Error. */
  function postJson(url, data) {
    return fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data)
    }).then(function (res) {
      return res.json().catch(function () { return {}; }).then(function (body) {
        if (!res.ok) throw new Error(body.error || ('Server error (' + res.status + ').'));
        return body;
      });
    }).catch(function (err) {
      if (err instanceof TypeError) {
        throw new Error('Cannot reach the server (it may still be waking up - try again in a moment).');
      }
      throw err;
    });
  }

  // ------------------------------------------------------------ player login

  $('loginForm').addEventListener('submit', function (ev) {
    ev.preventDefault();
    var username = $('usernameInput').value.trim();
    var password = $('passwordInput').value;
    if (!username || !password) return;
    $('loginBtn').disabled = true;
    $('loginError').textContent = '';

    postJson('/api/auth/login', { username: username, password: password })
      .then(function (player) {
        token = player.playerToken;
        myId = player.playerId;
        myName = player.playerName;
        store('playerToken', token);
        store('playerId', myId);
        store('playerName', myName);
        $('passwordInput').value = '';
        startGame();
      })
      .catch(function (err) { $('loginError').textContent = err.message; })
      .then(function () { $('loginBtn').disabled = false; });
  });

  // ------------------------------------------------------------- admin login

  $('showAdminBtn').addEventListener('click', function () {
    $('adminLoginError').textContent = '';
    show('admin-login', 'fwd');
    $('adminUserInput').focus();
  });
  $('backToPlayerBtn').addEventListener('click', showLogin);

  $('adminLoginForm').addEventListener('submit', function (ev) {
    ev.preventDefault();
    var username = $('adminUserInput').value.trim();
    var password = $('adminPassInput').value;
    if (!username || !password) return;
    $('adminLoginBtn').disabled = true;
    $('adminLoginError').textContent = '';

    postJson('/api/auth/admin/login', { username: username, password: password })
      .then(function (body) {
        store('adminToken', body.adminToken);
        store('adminRole', body.role);
        window.location.replace(adminPage(body.role)); // buzzer admin or scorer page
      })
      .catch(function (err) {
        $('adminLoginError').textContent = err.message;
        $('adminLoginBtn').disabled = false;
      });
  });

  $('backToLoginBtn').addEventListener('click', showLogin);

  $('logoutBtn').addEventListener('click', function () {
    var t = token;
    if (t) {
      fetch('/api/auth/logout', { method: 'POST', headers: { 'X-Player-Token': t } }).catch(function () { /* ignore */ });
    }
    logout('Logged out', 'You have logged out of the game.');
  });

  // Buzz button handlers are attached once; buzz() checks whether we are in a game.
  var buzzBtn = $('buzzBtn');
  // pointerdown fires earlier than click on phones => lower latency
  buzzBtn.addEventListener('pointerdown', function (ev) { ev.preventDefault(); buzz(); });
  buzzBtn.addEventListener('keydown', function (ev) {
    if (ev.key === ' ' || ev.key === 'Enter') { ev.preventDefault(); buzz(); }
  });
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'visible' && token) requestWakeLock();
  });

  // --------------------------------------------------------------- game / ws

  function startGame() {
    show('game', 'up');
    $('meName').textContent = myName || '';
    lastState = null;
    pending = false;
    setStatus('Connecting…', '');
    requestWakeLock();

    var proto = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
    client = new StompJs.Client({
      brokerURL: proto + window.location.host + '/ws-buzzer',
      connectHeaders: { playerToken: token },
      reconnectDelay: 2000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000
    });

    client.onConnect = function () {
      setStatus('Connected', '');
      client.subscribe('/topic/state', onStateMessage);
      client.subscribe('/app/state', onStateMessage); // immediate snapshot for us
    };
    client.onWebSocketClose = function () {
      if (token) setStatus('Reconnecting…', '');
    };
    client.onStompError = function (frame) {
      var msg = (frame.headers && frame.headers.message) || '';
      if (/unauthorized/i.test(msg)) {
        // token no longer valid (server restarted or game ended while we were offline)
        logout('Session expired', 'Your session is no longer valid. Please log in again.');
      }
    };
    client.activate();
  }

  function onStateMessage(msg) {
    render(JSON.parse(msg.body));
  }

  var lastState = null;
  var lastRankText = '';

  function buzz() {
    if (!client || !client.connected || pending) return;
    if (!lastState || !lastState.roundActive) return;
    if (lastState.queue.some(function (q) { return q.playerId === myId; })) return;
    pending = true;
    client.publish({ destination: '/app/buzz' });
    var wave = $('shockwave');
    wave.classList.remove('go');
    void wave.offsetWidth;
    wave.classList.add('go');
    if (navigator.vibrate) navigator.vibrate(40);
    $('buzzBtn').disabled = true;
    $('buzzBtn').classList.add('pressed');   // turns yellow right away, before the server answers
    $('buzzBtn').textContent = '…';
    // safety net: if no answer comes back, restore the button from the last known state
    setTimeout(function () { if (pending && lastState) render(lastState); }, 3000);
  }

  function render(state) {
    showMyPhoto(state);
    if (!token) return; // late message after logout
    lastState = state;
    pending = false;

    if (state.sessionEnded) {
      logout('Thanks for playing!', 'The session has ended. You have been logged out.');
      return;
    }
    var stillIn = state.players.some(function (p) { return p.playerId === myId; });
    if (!stillIn) {
      logout('You were signed out', 'The host removed you from the game, or your account logged in on another device.');
      return;
    }

    var myIndex = -1;
    state.queue.forEach(function (q, i) { if (q.playerId === myId) myIndex = i; });
    var btn = $('buzzBtn');
    var rankText = $('rankText');
    btn.className = '';

    if (myIndex >= 0) {
      btn.disabled = true;
      if (myIndex === 0) {
        btn.textContent = 'First!';
        btn.classList.add('first');
        rankText.textContent = 'You buzzed first! 🎉';
      } else {
        btn.textContent = '#' + (myIndex + 1);
        btn.classList.add('buzzed');
        rankText.textContent = 'You are number ' + (myIndex + 1);
      }
    } else if (state.roundActive) {
      btn.disabled = false;
      btn.textContent = 'Buzz!';
      rankText.textContent = '';
    } else {
      btn.disabled = true;
      btn.textContent = 'Wait';
      rankText.textContent = state.queue.length ? 'Buzzers are locked.' : 'Waiting for the host…';
    }

    if (rankText.textContent !== lastRankText) {
      rankText.classList.remove('changed');
      void rankText.offsetWidth;
      if (rankText.textContent) rankText.classList.add('changed');
      lastRankText = rankText.textContent;
    }

    setStatus(state.roundActive ? 'Buzzers open' : 'Locked', state.roundActive ? 'live' : 'locked');
  }

  /** A round profile picture, or the player's initials when there's no photo. */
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

  var myPhotoUrl;

  /** Shows the player's own profile photo next to their name (from the state broadcast). */
  function showMyPhoto(state) {
    var me = state.players.filter(function (p) { return p.playerId === myId; })[0];
    var url = me ? me.photoUrl || null : null;
    if (url === myPhotoUrl) return;
    myPhotoUrl = url;
    var box = $('mePhoto');
    box.textContent = '';
    if (me) box.appendChild(avatarEl(url, me.playerName, 'avatar sm'));
  }

  function setStatus(text, cls) {
    var el = $('roundStatus');
    el.textContent = text;
    el.className = 'status' + (cls ? ' ' + cls : '');
  }

  // ------------------------------------------------------------------- logout

  function logout(title, text) {
    store('playerToken', null);
    store('playerId', null);
    store('playerName', null);
    token = null;
    myId = null;
    lastState = null;
    pending = false;
    lastRankText = '';
    if (client) { client.deactivate(); client = null; }
    releaseWakeLock();
    $('endedTitle').textContent = title;
    $('endedText').textContent = text;
    show('ended', 'fwd');
  }

  // --------------------------------------------------------------- wake lock

  function requestWakeLock() {
    try {
      if ('wakeLock' in navigator && !wakeLock) {
        navigator.wakeLock.request('screen').then(function (lock) {
          wakeLock = lock;
          lock.addEventListener('release', function () { wakeLock = null; });
        }).catch(function () { /* not allowed: fine */ });
      }
    } catch (e) { /* ignore */ }
  }

  function releaseWakeLock() {
    try { if (wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) { /* ignore */ }
  }
})();
