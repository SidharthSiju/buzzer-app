(function () {
  'use strict';

  /*
   * Scores screen (admin only): every saved game, newest first. Pick one to see a table of
   * rounds x players; every score can be changed, rounds can be added by hand or removed,
   * and finished games can be deleted. Everything is stored in Firestore by the server.
   */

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
  var games = [];          // all games from the server
  var current = null;      // the game shown on the right (as saved)
  var working = null;      // its rounds being edited: [{number|null, buzzes, startedAt, scores:{}}]
  var dirty = false;

  if (!adminToken) {
    window.location.replace('/');
    return;
  }

  function api(method, url, data) {
    var opts = { method: method, headers: { 'X-Admin-Token': adminToken } };
    if (data !== undefined) {
      opts.headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(data);
    }
    return fetch(url, opts).then(function (res) {
      return res.json().catch(function () { return {}; }).then(function (body) {
        if (res.status === 401) {
          store('adminToken', null);
          window.location.replace('/');
          throw new Error('Admin login required.');
        }
        if (!res.ok) throw new Error(body.error || ('Server error (' + res.status + ').'));
        return body;
      });
    }, function () {
      throw new Error('Cannot reach the server. Check your connection.');
    });
  }

  // -------------------------------------------------------------- game list

  function loadGames(selectId) {
    return api('GET', '/api/admin/games').then(function (list) {
      games = list;
      $('listError').textContent = '';
      renderList();
      var wanted = selectId || (current && current.id) || hashId() || (games[0] && games[0].id);
      var g = games.filter(function (x) { return x.id === wanted; })[0] || games[0];
      if (g) select(g, true); else showEmptyDetail();
    }).catch(function (err) { $('listError').textContent = err.message; });
  }

  function hashId() {
    return new URLSearchParams(window.location.hash.slice(1)).get('game');
  }

  function renderList() {
    var box = $('gameList');
    box.textContent = '';
    $('gameListEmpty').classList.toggle('hidden', games.length > 0);
    games.forEach(function (g) {
      var item = document.createElement('button');
      item.type = 'button';
      item.className = 'game-item' + (current && current.id === g.id ? ' selected' : '');
      item.setAttribute('role', 'listitem');

      var top = document.createElement('div'); top.className = 'game-item-top';
      var when = document.createElement('strong'); when.textContent = formatDate(g.startedAt);
      var st = document.createElement('span');
      st.className = 'status' + (g.status === 'in_progress' ? ' live' : '');
      st.textContent = g.status === 'in_progress' ? 'In progress' : 'Finished';
      top.appendChild(when); top.appendChild(st);

      var players = document.createElement('div'); players.className = 'muted';
      players.textContent = g.players.map(function (p) { return p.displayName; }).join(', ') || 'No players';

      var result = document.createElement('div'); result.className = 'game-item-result';
      result.textContent = resultLine(g) + ' (' + g.rounds.length + ' question' + (g.rounds.length === 1 ? '' : 's') + ')';

      item.appendChild(top); item.appendChild(players); item.appendChild(result);
      item.addEventListener('click', function () {
        if (current && current.id === g.id) return;
        if (dirty && !confirm('You have unsaved changes. Discard them?')) return;
        select(g);
      });
      box.appendChild(item);
    });
  }

  function resultLine(g) {
    var totals = g.players.map(function (p) { return { name: p.displayName, pts: g.totals[p.username] || 0 }; });
    if (!totals.length) return 'No points yet';
    var best = Math.max.apply(null, totals.map(function (t) { return t.pts; }));
    var anyScored = g.rounds.some(function (r) { return Object.keys(r.scores).length > 0; });
    if (!anyScored) return 'No points yet';
    var leaders = totals.filter(function (t) { return t.pts === best; }).map(function (t) { return t.name; });
    var label = g.status === 'in_progress' ? 'Leading' : (leaders.length > 1 ? 'Tie' : 'Winner');
    return label + ': ' + leaders.join(' & ') + ' with ' + best;
  }

  // ------------------------------------------------------------ game detail

  function showEmptyDetail() {
    current = null; working = null; setDirty(false);
    $('detailEmpty').classList.remove('hidden');
    $('detailBody').classList.add('hidden');
  }

  function select(g, keepScroll) {
    current = g;
    working = g.rounds.map(function (r) {
      return { number: r.number, buzzes: r.buzzes, startedAt: r.startedAt, scores: Object.assign({}, r.scores) };
    });
    setDirty(false);
    history.replaceState(null, '', '#game=' + encodeURIComponent(g.id));
    $('saveError').textContent = '';
    $('saveOk').textContent = '';
    renderList();
    renderDetail();
    if (!keepScroll && window.matchMedia('(max-width: 899px)').matches) {
      $('detail').scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  function renderDetail() {
    var g = current;
    $('detailEmpty').classList.add('hidden');
    $('detailBody').classList.remove('hidden');
    $('detailBody').classList.remove('enter-fwd');
    void $('detailBody').offsetWidth;
    $('detailBody').classList.add('enter-fwd');

    $('detailTitle').textContent = formatDate(g.startedAt);
    var meta = g.players.length + ' player' + (g.players.length === 1 ? '' : 's');
    if (g.endedAt) meta += ', ' + formatDuration(g.endedAt - g.startedAt);
    $('detailMeta').textContent = meta;
    var live = g.status === 'in_progress';
    $('detailStatus').textContent = live ? 'In progress' : 'Finished';
    $('detailStatus').className = 'status' + (live ? ' live' : '');
    $('liveNote').hidden = !live;
    $('deleteGameBtn').disabled = live;
    $('deleteGameBtn').title = live ? 'End the game on the admin page before deleting it' : '';
    renderTable();
  }

  function renderTable() {
    var g = current;
    var table = $('editTable');
    table.textContent = '';

    var head = table.createTHead().insertRow();
    cell(head, 'th', 'Question');
    g.players.forEach(function (p) { cell(head, 'th', p.displayName).className = 'num'; });
    cell(head, 'th', '');

    var body = table.createTBody();
    if (!working.length) {
      var r = body.insertRow();
      var c = cell(r, 'td', 'No rounds. Use “+ Add round” to add one.');
      c.colSpan = g.players.length + 2;
      c.className = 'muted';
    }
    working.forEach(function (round, idx) {
      var row = body.insertRow();
      var label = cell(row, 'th', 'Q' + (idx + 1));
      label.scope = 'row';
      if (round.number === null) {
        var tag = document.createElement('span'); tag.className = 'round-tag'; tag.textContent = 'added';
        label.appendChild(tag);
      }

      var byUser = {};
      (round.buzzes || []).forEach(function (b) { byUser[b.username] = b; });

      g.players.forEach(function (p) {
        var td = cell(row, 'td', '');
        td.className = 'num';
        var input = document.createElement('input');
        input.type = 'number'; input.step = '1'; input.inputMode = 'numeric'; input.placeholder = '0';
        input.className = 'cell-input';
        input.setAttribute('aria-label', 'Question ' + (idx + 1) + ' points for ' + p.displayName);
        if (round.scores[p.username] !== undefined) input.value = round.scores[p.username];
        input.addEventListener('input', function () {
          var v = input.value.trim();
          input.classList.toggle('invalid', v !== '' && !/^-?\d+$/.test(v));
          if (v === '') delete round.scores[p.username];
          else if (/^-?\d+$/.test(v)) round.scores[p.username] = parseInt(v, 10);
          setDirty(true);
          renderTotals();
        });
        td.appendChild(input);
        var b = byUser[p.username];
        if (b) {
          var hint = document.createElement('div');
          hint.className = 'cell-hint' + (b.rank === 1 ? ' first' : '');
          hint.textContent = ordinal(b.rank) + ', ' + (b.reactionMs / 1000).toFixed(2) + ' s';
          td.appendChild(hint);
        }
      });

      var actions = cell(row, 'td', '');
      var del = document.createElement('button');
      del.type = 'button';
      del.className = 'small icon-btn';
      del.textContent = '✕';
      del.title = 'Remove question ' + (idx + 1);
      del.setAttribute('aria-label', 'Remove question ' + (idx + 1));
      del.addEventListener('click', function () {
        if (!confirm('Remove question ' + (idx + 1) + ' and its points?')) return;
        working.splice(idx, 1);
        setDirty(true);
        renderTable();
      });
      actions.appendChild(del);
    });

    var foot = table.createTFoot().insertRow();
    foot.id = 'totalsRow';
    renderTotals();
  }

  function renderTotals() {
    var row = $('totalsRow');
    if (!row) return;
    row.textContent = '';
    cell(row, 'th', 'Total');
    var totals = current.players.map(function (p) {
      return working.reduce(function (sum, r) { return sum + (r.scores[p.username] || 0); }, 0);
    });
    var best = Math.max.apply(null, totals.concat([0]));
    totals.forEach(function (t) {
      cell(row, 'td', String(t)).className = 'num' + (t === best && t > 0 ? ' leader' : '');
    });
    cell(row, 'td', '');
  }

  function cell(row, tag, text) {
    var c = document.createElement(tag);
    c.textContent = text;
    row.appendChild(c);
    return c;
  }

  function setDirty(d) {
    dirty = d;
    $('saveBtn').disabled = !d;
    $('discardBtn').disabled = !d;
    if (d) $('saveOk').textContent = '';
  }

  // ---------------------------------------------------------------- actions

  $('addRoundBtn').addEventListener('click', function () {
    working.push({ number: null, buzzes: [], startedAt: null, scores: {} });
    setDirty(true);
    renderTable();
    var inputs = $('editTable').querySelectorAll('tbody tr:last-child input');
    if (inputs[0]) inputs[0].focus();
  });

  $('discardBtn').addEventListener('click', function () {
    select(current, true);
  });

  $('saveBtn').addEventListener('click', function () {
    if ($('editTable').querySelector('input.invalid')) {
      $('saveError').textContent = 'Points must be whole numbers (negative is fine).';
      return;
    }
    $('saveBtn').disabled = true;
    $('saveError').textContent = '';
    var payload = { rounds: working.map(function (r) { return { number: r.number, scores: r.scores }; }) };
    api('PUT', '/api/admin/games/' + encodeURIComponent(current.id), payload)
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
    var id = current.id;
    api('DELETE', '/api/admin/games/' + encodeURIComponent(id))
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

  function ordinal(n) {
    var s = ['th', 'st', 'nd', 'rd'], v = n % 100;
    return n + (s[(v - 20) % 10] || s[v] || s[0]);
  }

  loadGames();
})();
