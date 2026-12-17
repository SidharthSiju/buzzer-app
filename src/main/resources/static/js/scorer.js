(function () {
  'use strict';

  /*
   * Scorer admin page. Independent of the buzzers: the scorer starts a game with the players taking
   * part, scores it round by round and question by question, and finishes the game to get the final
   * totals (which then show on the display screen). Every change is saved to the server right away.
   */

  var $ = function (id) { return document.getElementById(id); };
  var A = window.AdminCommon;

  var game = null;        // current game from the server (in progress or just finished)
  var onDisplay = false;
  var editor = null;
  var accountList = [];
  var picked = null;      // usernames ticked in the player picker (null = not touched yet)

  // autosave state
  var saveTimer = null;
  var saving = false;
  var pendingSave = false;
  var saveFailed = false;

  A.requireRole('scorer').then(start, function () { /* redirected */ });

  function start() {
    $('screen-checking').classList.add('hidden');
    $('screen-dash').classList.remove('hidden');
    $('screen-dash').classList.add('enter-up');
    A.initDisplayButtons();
    A.initLogout(function () { BuzzerKeepAlive.stop(); });
    loadPlayers(); // read-only list: only the buzzer admin manages accounts
    BuzzerKeepAlive.start(function (ok) {
      $('keepAlive').textContent = ok ? 'Keep-alive: on' : 'Keep-alive: retrying';
      $('keepAlive').className = 'status ' + (ok ? 'live' : 'locked');
    });

    editor = ScoreEditor.create($('editor'), { mode: 'live', onChange: onEdit });
    loadGame();
    window.addEventListener('beforeunload', function (ev) {
      if (saveTimer || saving || saveFailed) { ev.preventDefault(); ev.returnValue = ''; }
    });
  }

  function loadPlayers() {
    return A.api('GET', '/api/scorer/players')
      .then(function (list) { accountList = list; renderPicker(); })
      .catch(function (err) { $('startError').textContent = err.message; });
  }

  function loadGame() {
    return A.api('GET', '/api/scorer/game').then(function (b) {
      game = b.game;
      onDisplay = b.onDisplay;
      show();
    }).catch(function (err) { $('gameError').textContent = err.message; });
  }

  /** Shows the card for the current situation: start / in progress / finished. */
  function show() {
    var inProgress = game && game.status === 'in_progress';
    var finished = game && game.status === 'finished';
    $('startCard').classList.toggle('hidden', !!game);
    $('gameCard').classList.toggle('hidden', !inProgress);
    $('resultCard').classList.toggle('hidden', !finished);

    if (!game) {
      setSaveStatus('No game', '');
      renderPicker();
    } else if (inProgress) {
      $('gameMeta').textContent = 'Started ' + formatTime(game.startedAt) + ' with '
        + game.players.map(function (p) { return p.displayName; }).join(', ');
      editor.set(game);
      updateRoundButtons();
      setSaveStatus('All changes saved', 'live');
    } else {
      renderResult();
      setSaveStatus('Game finished', '');
    }
  }

  // ------------------------------------------------------------ player picker

  function renderPicker() {
    var box = $('pickList');
    if (!box || game) return;
    box.textContent = '';
    $('pickEmpty').classList.toggle('hidden', accountList.length > 0);
    $('startBtn').disabled = accountList.length === 0;
    if (picked === null) {
      picked = accountList.filter(function (a) { return a.online; }).map(function (a) { return a.username; });
    }
    accountList.forEach(function (a) {
      var label = document.createElement('label');
      label.className = 'pick' + (picked.indexOf(a.username) >= 0 ? ' on' : '');
      var cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = picked.indexOf(a.username) >= 0;
      cb.addEventListener('change', function () {
        if (cb.checked) { if (picked.indexOf(a.username) < 0) picked.push(a.username); }
        else picked = picked.filter(function (u) { return u !== a.username; });
        label.classList.toggle('on', cb.checked);
      });
      var pic = A.avatarEl(a.photoUrl, a.displayName, 'avatar md');
      var text = document.createElement('span'); text.className = 'pick-text';
      var name = document.createElement('strong'); name.textContent = a.displayName;
      var note = document.createElement('span'); note.className = 'muted';
      note.textContent = a.online ? 'logged in to the buzzer' : '@' + a.username;
      text.appendChild(name); text.appendChild(note);
      label.appendChild(cb); label.appendChild(pic); label.appendChild(text);
      box.appendChild(label);
    });
  }

  $('startBtn').addEventListener('click', function () {
    var players = accountList.map(function (a) { return a.username; })
      .filter(function (u) { return picked && picked.indexOf(u) >= 0; }); // in account-list order
    $('startError').textContent = '';
    if (!players.length) { $('startError').textContent = 'Tick at least one player.'; return; }
    $('startBtn').disabled = true;
    A.api('POST', '/api/scorer/game', { players: players })
      .then(function (b) { game = b.game; onDisplay = b.onDisplay; picked = null; show(); })
      .catch(function (err) { $('startError').textContent = err.message; })
      .then(function () { $('startBtn').disabled = false; });
  });

  // --------------------------------------------------------------- scoring

  function onEdit(rounds, structural) {
    saveFailed = false;
    setSaveStatus('Saving…', 'locked');
    clearTimeout(saveTimer);
    saveTimer = setTimeout(saveNow, structural ? 0 : 700);
    if (structural) updateRoundButtons();
  }

  function payload() {
    return {
      rounds: editor.rounds().map(function (r) {
        return { finished: r.finished, questions: r.questions.map(function (q) { return { scores: q.scores }; }) };
      })
    };
  }

  /** Saves the whole score sheet; one save at a time, the latest state always wins. */
  function saveNow() {
    saveTimer = null;
    if (saving) { pendingSave = true; return Promise.resolve(); }
    if (editor.hasInvalid()) {
      setSaveStatus('Fix the points in red', 'locked');
      return Promise.resolve();
    }
    saving = true;
    return A.api('PUT', '/api/scorer/game', payload())
      .then(function (b) {
        game = b.game;
        saveFailed = false;
        $('gameError').textContent = '';
        if (!pendingSave) setSaveStatus('All changes saved', 'live');
      })
      .catch(function (err) {
        saveFailed = true;
        setSaveStatus('Not saved, retrying…', 'locked');
        $('gameError').textContent = err.message;
        saveTimer = setTimeout(saveNow, 3000);
      })
      .then(function () {
        saving = false;
        if (pendingSave) { pendingSave = false; return saveNow(); }
      });
  }

  /** Waits until everything typed so far is saved. */
  function flush() {
    if (saveTimer) { clearTimeout(saveTimer); saveTimer = null; return saveNow().then(flush); }
    if (saving || pendingSave) return new Promise(function (r) { setTimeout(r, 150); }).then(flush);
    return saveFailed ? Promise.reject(new Error('Some points could not be saved. Check your connection.')) : Promise.resolve();
  }

  function updateRoundButtons() {
    var rounds = editor.rounds();
    var allDone = rounds.every(function (r) { return r.finished; });
    $('nextRoundBtn').classList.toggle('hidden', !allDone);
    $('nextRoundBtn').textContent = '+ Start round ' + (rounds.length + 1);
    var lastDone = lastFinishedRound();
    $('roundStandingsBtn').classList.toggle('hidden', !lastDone);
    $('roundStandingsBtn').textContent = '📊 Standings after round ' + lastDone;
  }

  /** Number of the latest finished round (0 if none yet). */
  function lastFinishedRound() {
    var rounds = editor.rounds();
    for (var i = rounds.length - 1; i >= 0; i--) if (rounds[i].finished) return i + 1;
    return 0;
  }

  $('roundStandingsBtn').addEventListener('click', function () {
    var n = lastFinishedRound();
    if (!game || !n) return;
    if (editor.hasInvalid()) { alert('Fix the points marked in red first (whole numbers only).'); return; }
    A.openStandings(game.id, n, flush);
  });

  $('nextRoundBtn').addEventListener('click', function () { editor.addRound(); });

  $('finishGameBtn').addEventListener('click', function () {
    if (editor.hasInvalid()) { alert('Fix the points marked in red first (whole numbers only).'); return; }
    var open = editor.rounds().some(function (r) { return !r.finished; });
    var msg = 'Finish the game? ' + (open ? 'The round in play will be finished too. ' : '')
      + 'The final totals will be worked out and shown on the display screen.';
    if (!confirm(msg)) return;
    $('finishGameBtn').disabled = true;
    flush()
      .then(function () { return A.api('POST', '/api/scorer/game/finish'); })
      .then(function (b) {
        game = b.game;
        onDisplay = b.onDisplay;
        if (!game) alert('The game had no questions, so it was not saved.');
        show();
      })
      .catch(function (err) { $('gameError').textContent = err.message; })
      .then(function () { $('finishGameBtn').disabled = false; });
  });

  // ---------------------------------------------------------- final standings

  function renderResult() {
    $('resultMeta').textContent = formatTime(game.startedAt) + ' to ' + formatTime(game.endedAt) + ', '
      + game.rounds.length + ' round' + (game.rounds.length === 1 ? '' : 's');
    var list = $('standings');
    list.textContent = '';
    ScoreEditor.standings(game).forEach(function (e, i) {
      var li = document.createElement('li');
      li.className = e.rank === 1 ? 'first' : '';
      li.style.setProperty('--i', i);
      var rank = document.createElement('span'); rank.className = 'rank'; rank.textContent = e.rank;
      var name = document.createElement('span'); name.className = 'name'; name.textContent = e.name;
      var total = document.createElement('span'); total.className = 'total'; total.textContent = e.total;
      li.appendChild(rank); li.appendChild(name); li.appendChild(total);
      list.appendChild(li);
    });
    var holder = $('resultTable');
    holder.textContent = '';
    holder.appendChild(ScoreEditor.summaryTable(game));
    $('editResultLink').href = '/scores.html#game=' + encodeURIComponent(game.id);
    renderDisplayState();
  }

  function renderDisplayState() {
    $('displayState').textContent = onDisplay ? 'On the display screen' : 'Not on the display';
    $('displayState').className = 'status' + (onDisplay ? ' live' : '');
    $('displayToggleBtn').textContent = onDisplay ? 'Hide from display' : 'Show on display';
  }

  $('displayToggleBtn').addEventListener('click', function () {
    A.api('POST', '/api/scorer/display', { show: !onDisplay })
      .then(function (b) { onDisplay = b.onDisplay; renderDisplayState(); })
      .catch(function (err) { $('resultError').textContent = err.message; });
  });

  $('standingsBtn').addEventListener('click', function () {
    if (game && game.status === 'finished') A.openStandings(game.id);
  });

  $('newScoringGameBtn').addEventListener('click', function () {
    game = null; // the finished game stays saved; pick players for the next one
    picked = null;
    show();
    loadPlayers(); // refresh who's logged in to the buzzer
  });

  // ---------------------------------------------------------------- helpers

  function setSaveStatus(text, cls) {
    $('saveStatus').textContent = text;
    $('saveStatus').className = 'status' + (cls ? ' ' + cls : '');
  }

  function formatTime(ms) {
    if (!ms) return '?';
    return new Date(ms).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
  }
})();
