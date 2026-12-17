(function () {
  'use strict';

  /*
   * Big-screen view: one podium per player (laid out for 4). Each podium lights up the moment
   * that player buzzes and shows their position, their reaction time (from "New question")
   * and the gap to whoever was first. Read-only: it can watch the game but not change it.
   * It plays the buzzer sound every time a player buzzes (the only screen that makes a sound).
   * Browsers only allow sound after a click or key press on the page, so the sound button asks
   * for one click until then.
   */

  var SLOTS = 4;
  var $ = function (id) { return document.getElementById(id); };

  function store(key, val) {
    try {
      if (val === null) sessionStorage.removeItem(key); else sessionStorage.setItem(key, val);
    } catch (e) { /* ignore */ }
  }
  function load(key) {
    try { return sessionStorage.getItem(key); } catch (e) { return null; }
  }

  // The admin page opens /display.html#t=<token>. Keep it for this tab and clean the address bar.
  var hashToken = new URLSearchParams(window.location.hash.slice(1)).get('t');
  if (hashToken) {
    store('displayToken', hashToken);
    history.replaceState(null, '', window.location.pathname);
  }
  var token = load('displayToken');

  var client = null;
  var wakeLock = null;
  var audioCtx = null;
  var soundOn = true;
  var podiumKey = null;   // player ids the podiums were built for
  var podiums = {};       // playerId -> { el, light, num, place, time, gap }

  if (!token) {
    noAccess('Display screen', 'Open this screen from the admin page with the “Open display screen” button.');
  } else {
    $('screen-stage').classList.remove('hidden');
    connect();
    BuzzerKeepAlive.start();   // keeps the Render server awake while the big screen is up
    requestWakeLock();
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible') requestWakeLock();
    });
  }

  function noAccess(title, text) {
    $('noAccessTitle').textContent = title;
    $('noAccessText').textContent = text;
    $('screen-stage').classList.add('hidden');
    $('screen-noaccess').classList.remove('hidden');
  }

  // ------------------------------------------------------------- connection

  function connect() {
    var proto = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
    client = new StompJs.Client({
      brokerURL: proto + window.location.host + '/ws-buzzer',
      connectHeaders: { displayToken: token },
      reconnectDelay: 2000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000
    });
    client.onConnect = function () {
      client.subscribe('/topic/state', function (m) { render(JSON.parse(m.body)); });
      client.subscribe('/app/state', function (m) { render(JSON.parse(m.body)); });
    };
    client.onWebSocketClose = function () { setStatus('Reconnecting…', 'locked'); };
    client.onStompError = function (frame) {
      var msg = (frame.headers && frame.headers.message) || '';
      if (/unauthorized/i.test(msg)) {
        store('displayToken', null);
        client.deactivate();
        BuzzerKeepAlive.stop();
        noAccess('Display link expired', 'Open the display again from the admin page with the “Open display screen” button.');
      }
    };
    client.activate();
  }

  // ----------------------------------------------------------------- render

  function render(state) {
    if (state.sessionEnded) setStatus('Game ended', '');
    else if (state.roundActive) setStatus('Buzzers open', 'live');
    else setStatus('Buzzers locked', 'locked');

    var key = state.players.map(function (p) { return p.playerId; }).join(',');
    if (key !== podiumKey) {
      buildPodiums(state.players);
      podiumKey = key;
    }

    var byPlayer = {};
    var newBuzzes = 0;
    state.queue.forEach(function (q) { byPlayer[q.playerId] = q; });

    Object.keys(podiums).forEach(function (id) {
      var p = podiums[id];
      var q = byPlayer[id];
      var wasBuzzed = p.el.classList.contains('buzzed');

      p.el.classList.toggle('armed', state.roundActive && !q);
      p.el.classList.toggle('buzzed', !!q);
      p.el.classList.toggle('first', !!q && q.rank === 1);

      if (q) {
        p.num.textContent = q.rank;
        p.place.textContent = ordinal(q.rank);
        p.time.textContent = formatReaction(q.reactionMs);
        p.gap.textContent = q.rank === 1 ? 'First to buzz' : formatGap(q.deltaMs) + ' behind';
        if (!wasBuzzed) {
          fire(p);
          setTimeout(buzzerSound, newBuzzes * 140);   // one buzz each, slightly apart if they arrive together
          newBuzzes++;
        }
      } else {
        p.num.textContent = '';
        p.place.textContent = '';
        p.time.textContent = '';
        p.gap.textContent = '';
      }
    });
  }

  function buildPodiums(players) {
    var box = $('podiums');
    box.textContent = '';
    podiums = {};
    var count = Math.max(SLOTS, players.length);
    box.style.setProperty('--count', count);

    for (var i = 0; i < count; i++) {
      var player = players[i];
      var el = document.createElement('div');
      el.className = 'podium' + (player ? '' : ' empty');

      var lamp = document.createElement('div'); lamp.className = 'lamp';
      var light = document.createElement('div'); light.className = 'light';
      var num = document.createElement('span'); num.className = 'num';
      var wave = document.createElement('span'); wave.className = 'shockwave';
      light.appendChild(num);
      lamp.appendChild(light); lamp.appendChild(wave);

      var plate = document.createElement('div'); plate.className = 'plate';
      var name = document.createElement('div'); name.className = 'pname';
      name.textContent = player ? player.playerName : 'Waiting for player';
      var result = document.createElement('div'); result.className = 'result';
      var place = document.createElement('div'); place.className = 'place';
      var time = document.createElement('div'); time.className = 'time';
      var gap = document.createElement('div'); gap.className = 'gap';
      result.appendChild(place); result.appendChild(time); result.appendChild(gap);
      plate.appendChild(name); plate.appendChild(result);

      el.appendChild(lamp); el.appendChild(plate);
      box.appendChild(el);

      if (player) {
        podiums[player.playerId] = { el: el, num: num, place: place, time: time, gap: gap, wave: wave };
      }
    }
  }

  /** The moment a player buzzes: the lamp flashes and sends out a ring. */
  function fire(p) {
    p.el.classList.remove('fire');
    p.wave.classList.remove('go');
    void p.el.offsetWidth;
    p.el.classList.add('fire');
    p.wave.classList.add('go');
  }

  function ordinal(n) {
    var s = ['th', 'st', 'nd', 'rd'];
    var v = n % 100;
    return n + (s[(v - 20) % 10] || s[v] || s[0]);
  }

  function formatReaction(ms) {
    return (ms / 1000).toFixed(2) + ' s';
  }

  function formatGap(ms) {
    return ms < 1000 ? '+' + ms.toFixed(1) + ' ms' : '+' + (ms / 1000).toFixed(2) + ' s';
  }

  function setStatus(text, cls) {
    var el = $('roundStatus');
    el.textContent = text;
    el.className = 'status big' + (cls ? ' ' + cls : '');
  }

  // ------------------------------------------------------------ screen tools

  $('fullBtn').addEventListener('click', function () {
    unlockAudio();
    if (document.fullscreenElement) {
      document.exitFullscreen();
    } else if (document.documentElement.requestFullscreen) {
      document.documentElement.requestFullscreen().catch(function () { /* ignore */ });
    }
  });
  document.addEventListener('fullscreenchange', function () {
    $('fullBtn').textContent = document.fullscreenElement ? '⛶ Exit full screen' : '⛶ Full screen';
  });

  var waitingAtPress = false;   // was the button asking for a click when this press started?
  $('soundBtn').addEventListener('click', function () {
    soundOn = waitingAtPress ? true : !soundOn;   // the first click just turns sound on
    waitingAtPress = false;
    unlockAudio();
  });
  // any click or key press on the screen lets the browser play sound from then on
  function onPress() {
    waitingAtPress = soundOn && !audioReady();
    unlockAudio();
  }
  document.addEventListener('pointerdown', onPress, true);
  document.addEventListener('keydown', onPress, true);

  function audioReady() {
    return !!audioCtx && audioCtx.state === 'running';
  }

  function unlockAudio() {
    try {
      if (!audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)();
      if (audioCtx.state === 'suspended') audioCtx.resume().then(renderSoundBtn, renderSoundBtn);
    } catch (e) { /* ignore */ }
    renderSoundBtn();
  }

  function renderSoundBtn() {
    var btn = $('soundBtn');
    var waiting = soundOn && !audioReady();
    btn.textContent = !soundOn ? '🔇 Sound off' : waiting ? '🔈 Click to turn on sound' : '🔊 Sound on';
    btn.classList.toggle('attention', waiting);
    btn.setAttribute('aria-pressed', String(soundOn && !waiting));
  }
  renderSoundBtn();

  /** Game-show style buzzer: two low detuned square waves. */
  function buzzerSound() {
    if (!soundOn || !audioCtx) return;
    try {
      var t = audioCtx.currentTime;
      var gain = audioCtx.createGain();
      gain.gain.setValueAtTime(0.0001, t);
      gain.gain.exponentialRampToValueAtTime(0.18, t + 0.02);
      gain.gain.setValueAtTime(0.18, t + 0.45);
      gain.gain.exponentialRampToValueAtTime(0.0001, t + 0.6);
      gain.connect(audioCtx.destination);
      [196, 203].forEach(function (f) {
        var osc = audioCtx.createOscillator();
        osc.type = 'square';
        osc.frequency.value = f;
        osc.connect(gain);
        osc.start(t);
        osc.stop(t + 0.62);
      });
    } catch (e) { /* ignore */ }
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
