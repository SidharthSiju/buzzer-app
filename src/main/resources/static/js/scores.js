(function () {
  'use strict';

  /*
   * Score history (scorer admin only): every scoring game, newest first. Pick one to see its totals
   * and its rounds and questions; every point can be changed, questions and rounds added or removed,
   * and finished games deleted. Everything is stored in Firestore by the server.
   */

  var $ = function (id) { return document.getElementById(id); };
  var A = window.AdminCommon;

  var games = [];       // all games from the server
  var current = null;   // the game shown on the right (as saved)
  var editor = null;
  var dirty = false;

  A.requireRole('scorer').then(function () {
    editor = ScoreEditor.create($('editor'), {
      mode: 'history',
      onChange: function () { setDirty(true); renderSummary(); }
    });
    loadGames();
  }, function () { /* redirected */ });

  // -------------------------------------------------------------- game list

  function loadGames(selectId) {
    return A.api('GET', '/api/scorer/games').then(function (list) {
      games = list;
      $('listError').textContent = '';
      var wanted = selectId || (current && current.id) || hashId() || (games[0] && games[0].id);
      var g = games.filter(function (x) { return x.id === wanted; })[0] || games[0];
      renderList(g);
      if (g) select(g, true); else showEmptyDetail();
    }).catch(function (err) { $('listError').textContent = err.message; });
  }

  function hashId() {
    return new URLSearchParams(window.location.hash.slice(1)).get('game');
  }

  function renderList(selected) {
    var box = $('gameList');
    box.textContent = '';
    $('gameListEmpty').classList.toggle('hidden', games.length > 0);
    games.forEach(function (g) {
      var item = document.createElement('button');
      item.type = 'button';
      item.className = 'game-item' + (selected && selected.id === g.id ? ' selected' : '');
      item.setAttribute('role', 'listitem');

      var top = document.createElement('div'); top.className = 'game-item-top';
      var when = document.createElement('strong'); when.textContent = formatDate(g.startedAt);
      var st = document.createElement('span');
      st.className = 'status' + (g.status === 'in_progress' ? ' live' : '');
      st.textContent = g.status === 'in_progress' ? 'In progress' : 'Finished';
      top.appendChild(when); top.appendChild(st);

      var players = document.createElement('div'); players.className = 'muted';
      players.textContent = g.players.map(function (p) { return p.displayName; }).join(', ') || 'No players';

      var questions = g.rounds.reduce(function (n, r) { return n + r.questions.length; }, 0);
      var result = document.createElement('div'); result.className = 'game-item-result';
      result.textContent = resultLine(g);
      var size = document.createElement('div'); size.className = 'muted';
      size.textContent = g.rounds.length + ' round' + (g.rounds.length === 1 ? '' : 's') + ', '
        + questions + ' question' + (questions === 1 ? '' : 's');

      item.appendChild(top); item.appendChild(players); item.appendChild(result); item.appendChild(size);
      item.addEventListener('click', function () {
        if (current && current.id === g.id) return;
        if (dirty && !confirm('You have unsaved changes. Discard them?')) return;
        select(g);
      });
      box.appendChild(item);
    });
  }

  function resultLine(g) {
    if (g.status === 'in_progress') return 'Still being scored';
    var top = ScoreEditor.standings(g);
    if (!top.length || top[0].total === 0 && top.every(function (e) { return e.total === 0; })) return 'No points';
    var leaders = top.filter(function (e) { return e.rank === 1; }).map(function (e) { return e.name; });
    return (leaders.length > 1 ? 'Tie: ' : 'Winner: ') + leaders.join(' & ') + ' with ' + top[0].total;
  }

  // ------------------------------------------------------------ game detail

  function showEmptyDetail() {
    current = null;
    setDirty(false);
    $('detailEmpty').classList.remove('hidden');
    $('detailBody').classList.add('hidden');
  }

  function select(g, keepScroll) {
    current = g;
    setDirty(false);
    history.replaceState(null, '', '#game=' + encodeURIComponent(g.id));
    $('saveError').textContent = '';
    $('saveOk').textContent = '';
    renderList(g);

    $('detailEmpty').classList.add('hidden');
    var body = $('detailBody');
    body.classList.remove('hidden', 'enter-fwd');
    void body.offsetWidth;
    body.classList.add('enter-fwd');

    $('detailTitle').textContent = formatDate(g.startedAt);
    var meta = g.players.length + ' player' + (g.players.length === 1 ? '' : 's');
    if (g.endedAt) meta += ', ' + formatDuration(g.endedAt - g.startedAt);
    $('detailMeta').textContent = meta;
    var live = g.status === 'in_progress';
    $('detailStatus').textContent = live ? 'In progress' : 'Finished';
    $('detailStatus').className = 'status' + (live ? ' live' : '');
    $('liveNote').hidden = !live;
    $('deleteGameBtn').disabled = live;
    $('standingsBtn').disabled = live;
    $('standingsBtn').title = live ? 'Finish the game on the scorer page first' : 'Opens the final standings reveal in a new window';
    $('deleteGameBtn').title = live ? 'Finish the game on the scorer page before deleting it' : '';

    editor.set(g);
    renderSummary();
    if (!keepScroll && window.matchMedia('(max-width: 899px)').matches) {
      $('detail').scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  /** Totals table, kept up to date while editing. */
  function renderSummary() {
    var holder = $('summary');
    holder.textContent = '';
    holder.appendChild(ScoreEditor.summaryTable({ players: current.players, rounds: editor.rounds() }));
  }

  function setDirty(d) {
    dirty = d;
    $('saveBtn').disabled = !d;
    $('discardBtn').disabled = !d;
    $('dirtyNote').textContent = d ? 'Unsaved changes' : '';
    if (d) $('saveOk').textContent = '';
  }

  // ---------------------------------------------------------------- actions

  $('discardBtn').addEventListener('click', function () { select(current, true); });

  $('standingsBtn').addEventListener('click', function () {
    if (!current || current.status !== 'finished') return;
    if (dirty) { alert('Save your changes first, so the standings show the new totals.'); return; }
    A.openStandings(current.id);
  });

  $('saveBtn').addEventListener('click', function () {
    if (editor.hasInvalid()) {
      $('saveError').textContent = 'Points must be whole numbers (negative is fine).';
      return;
    }
    $('saveBtn').disabled = true;
    $('saveError').textContent = '';
    var payload = {
      rounds: editor.rounds().map(function (r) {
        return { finished: r.finished, questions: r.questions.map(function (q) { return { scores: q.scores }; }) };
      })
    };
    A.api('PUT', '/api/scorer/games/' + encodeURIComponent(current.id), payload)
      .then(function (g) {
        games = games.map(function (x) { return x.id === g.id ? g : x; });
        select(g, true);
        $('saveOk').textContent = 'Saved.';
      })
      .catch(function (err) {
        $('saveError').textContent = err.message;
        $('saveBtn').disabled = false;
      });
  });

  $('deleteGameBtn').addEventListener('click', function () {
    if (!current) return;
    if (!confirm('Delete the game from ' + formatDate(current.startedAt) + ' and all its scores? This can\'t be undone.')) return;
    A.api('DELETE', '/api/scorer/games/' + encodeURIComponent(current.id))
      .then(function () {
        current = null;
        setDirty(false);
        history.replaceState(null, '', window.location.pathname);
        return loadGames();
      })
      .catch(function (err) { $('saveError').textContent = err.message; });
  });

  window.addEventListener('beforeunload', function (ev) {
    if (dirty) { ev.preventDefault(); ev.returnValue = ''; }
  });

  // ---------------------------------------------------------------- helpers

  function formatDate(ms) {
    if (!ms) return 'Unknown date';
    return new Date(ms).toLocaleString(undefined, {
      weekday: 'short', day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit'
    });
  }

  function formatDuration(ms) {
    var min = Math.round(ms / 60000);
    if (min < 60) return min + ' min';
    return Math.floor(min / 60) + ' h ' + (min % 60) + ' min';
  }
})();
