(function () {
  'use strict';

  /*
   * Editable score sheet shared by the scorer page (live) and the score history screen.
   * A game is a list of rounds; each round is a list of questions; each question has points per player.
   *
   *   var ed = ScoreEditor.create(containerEl, { mode: 'live' | 'history', onChange: fn(rounds, structural) });
   *   ed.set(game);         // game = { players: [{username, displayName}], rounds: [...] }
   *   ed.rounds();          // [{ finished, questions: [{ scores: {username: points} }] }]
   *
   * live:    the open round can be finished ("Finish round"); round totals appear once a round is finished.
   * history: every round shows its totals; rounds can be added and removed.
   * Typing a point calls onChange(rounds, false); adding/removing/finishing calls onChange(rounds, true).
   * Enter moves down a column; Enter on the last question of a round adds the next question.
   */

  var INT = /^-?\d+$/;

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text !== undefined) e.textContent = text;
    return e;
  }

  function sumRound(round, username) {
    return round.questions.reduce(function (s, q) { return s + (q.scores[username] || 0); }, 0);
  }

  function create(container, opts) {
    var mode = opts.mode || 'live';
    var players = [];
    var rounds = [];
    var expanded = {}; // live mode: finished rounds the scorer opened up to edit

    function set(game) {
      players = game.players.slice();
      rounds = game.rounds.map(function (r) {
        return {
          finished: !!r.finished,
          questions: r.questions.map(function (q) { return { scores: Object.assign({}, q.scores) }; })
        };
      });
      render();
    }

    function changed(structural) {
      if (opts.onChange) opts.onChange(rounds, structural);
    }

    function render(focus) {
      container.textContent = '';
      if (!rounds.length) {
        container.appendChild(el('p', 'muted', mode === 'live'
          ? 'No rounds yet.'
          : 'No rounds. Use “+ Add round” to add one.'));
      }
      rounds.forEach(function (round, ri) { container.appendChild(renderRound(round, ri)); });

      if (mode === 'history') {
        var add = el('button', '', '+ Add round');
        add.type = 'button';
        add.addEventListener('click', function () {
          rounds.push({ finished: true, questions: [{ scores: {} }] });
          changed(true);
          render({ round: rounds.length - 1, question: 0, col: 0 });
        });
        var bar = el('div', 'detail-actions'); bar.appendChild(add);
        container.appendChild(bar);
      }

      if (focus) {
        var sel = 'input[data-r="' + focus.round + '"][data-q="' + focus.question + '"][data-c="' + (focus.col || 0) + '"]';
        var inp = container.querySelector(sel);
        if (inp) { inp.focus(); inp.select(); }
      }
    }

    function renderRound(round, ri) {
      var open = mode === 'live' && !round.finished;
      var collapsed = mode === 'live' && round.finished && !expanded[ri];
      var block = el('section', 'round-block' + (open ? ' open' : '') + (round.finished ? ' done' : ''));

      var head = el('div', 'round-head');
      var title = el('h3', 'round-title', 'Round ' + (ri + 1));
      head.appendChild(title);
      if (mode === 'live') {
        head.appendChild(el('span', 'status' + (open ? ' live' : ''), open ? 'In play' : 'Done'));
      }
      head.appendChild(el('span', 'muted round-count', round.questions.length + ' question' + (round.questions.length === 1 ? '' : 's')));
      var tools = el('div', 'round-tools');
      if (mode === 'live' && round.finished) {
        var toggle = el('button', 'small', collapsed ? 'Edit points' : 'Hide questions');
        toggle.type = 'button';
        toggle.addEventListener('click', function () { expanded[ri] = !expanded[ri]; render(); });
        var reopen = el('button', 'small', 'Reopen round');
        reopen.type = 'button';
        reopen.title = 'Put this round back in play';
        reopen.addEventListener('click', function () {
          round.finished = false;
          delete expanded[ri];
          changed(true);
          render();
        });
        tools.appendChild(toggle);
        // only the newest finished round can be reopened while no other round is in play
        if (!rounds.some(function (r) { return !r.finished; })) tools.appendChild(reopen);
      }
      if (mode === 'history') {
        var del = el('button', 'small icon-btn', 'Remove round');
        del.type = 'button';
        del.addEventListener('click', function () {
          if (!confirm('Remove round ' + (ri + 1) + ' and all its points?')) return;
          rounds.splice(ri, 1);
          changed(true);
          render();
        });
        tools.appendChild(del);
      }
      head.appendChild(tools);
      block.appendChild(head);

      var showTotals = mode === 'history' || round.finished;
      if (collapsed) {
        block.appendChild(totalsStrip(round));
        return block;
      }

      var scroll = el('div', 'table-scroll');
      var table = el('table', 'scores editable');
      var hr = table.createTHead().insertRow();
      hr.appendChild(el('th', '', 'Question'));
      players.forEach(function (p) { hr.appendChild(el('th', 'num', p.displayName)); });
      hr.appendChild(el('th', ''));

      var body = table.createTBody();
      round.questions.forEach(function (q, qi) {
        var row = body.insertRow();
        var label = el('th', '', 'Q' + (qi + 1)); label.scope = 'row';
        row.appendChild(label);
        players.forEach(function (p, ci) {
          var td = el('td', 'num');
          var input = el('input', 'cell-input');
          input.type = 'number'; // phone keyboards offer a minus sign (for penalties) on number inputs
          input.step = '1';
          input.autocomplete = 'off';
          input.placeholder = '0';
          input.dataset.r = ri; input.dataset.q = qi; input.dataset.c = ci;
          input.setAttribute('aria-label', 'Round ' + (ri + 1) + ', question ' + (qi + 1) + ', points for ' + p.displayName);
          if (q.scores[p.username] !== undefined) input.value = q.scores[p.username];
          input.addEventListener('input', function () {
            var v = input.value.trim();
            var ok = v === '' || INT.test(v);
            input.classList.toggle('invalid', !ok);
            if (!ok) return;
            if (v === '') delete q.scores[p.username]; else q.scores[p.username] = parseInt(v, 10);
            if (showTotals) updateTotals(block, round);
            changed(false);
          });
          input.addEventListener('keydown', function (ev) {
            if (ev.key !== 'Enter') return;
            ev.preventDefault();
            if (qi + 1 < round.questions.length) {
              render({ round: ri, question: qi + 1, col: ci });
            } else if (!round.finished || mode === 'history') {
              round.questions.push({ scores: {} });
              changed(true);
              render({ round: ri, question: qi + 1, col: ci });
            }
          });
          td.appendChild(input);
          row.appendChild(td);
        });
        var act = el('td', '');
        var x = el('button', 'small icon-btn', '✕');
        x.type = 'button';
        x.title = 'Remove question ' + (qi + 1);
        x.setAttribute('aria-label', 'Remove round ' + (ri + 1) + ' question ' + (qi + 1));
        x.addEventListener('click', function () {
          var hasPoints = Object.keys(q.scores).length > 0;
          if (hasPoints && !confirm('Remove question ' + (qi + 1) + ' and its points?')) return;
          round.questions.splice(qi, 1);
          changed(true);
          render();
        });
        act.appendChild(x);
        row.appendChild(act);
      });

      if (showTotals) {
        var foot = table.createTFoot().insertRow();
        foot.className = 'round-total-row';
        foot.appendChild(el('th', '', 'Round total'));
        players.forEach(function (p) { foot.appendChild(el('td', 'num', String(sumRound(round, p.username)))); });
        foot.appendChild(el('td', ''));
      }
      scroll.appendChild(table);
      block.appendChild(scroll);

      var actions = el('div', 'round-actions');
      var addQ = el('button', '', '+ Add question');
      addQ.type = 'button';
      addQ.addEventListener('click', function () {
        round.questions.push({ scores: {} });
        changed(true);
        render({ round: ri, question: round.questions.length - 1, col: 0 });
      });
      actions.appendChild(addQ);
      if (open) {
        actions.appendChild(el('span', 'spacer'));
        actions.appendChild(el('span', 'muted hint-inline', 'Round totals appear when you finish the round.'));
        var fin = el('button', 'primary', 'Finish round ' + (ri + 1));
        fin.type = 'button';
        fin.addEventListener('click', function () {
          if (container.querySelector('input.invalid')) {
            alert('Fix the points marked in red first (whole numbers only).');
            return;
          }
          round.finished = true;
          changed(true);
          render();
        });
        actions.appendChild(fin);
      }
      block.appendChild(actions);
      return block;
    }

    /** One-line totals for a collapsed finished round. */
    function totalsStrip(round) {
      var strip = el('div', 'totals-strip');
      players.forEach(function (p) {
        var item = el('div', 'totals-item');
        item.appendChild(el('span', 'muted', p.displayName));
        item.appendChild(el('strong', '', String(sumRound(round, p.username))));
        strip.appendChild(item);
      });
      return strip;
    }

    function updateTotals(block, round) {
      var cells = block.querySelectorAll('.round-total-row td.num');
      players.forEach(function (p, i) { if (cells[i]) cells[i].textContent = String(sumRound(round, p.username)); });
    }

    return {
      set: set,
      rounds: function () { return rounds; },
      hasInvalid: function () { return !!container.querySelector('input.invalid'); },
      /** Adds the next round in play (live mode). */
      addRound: function () {
        rounds.push({ finished: false, questions: [{ scores: {} }] });
        changed(true);
        render({ round: rounds.length - 1, question: 0, col: 0 });
      }
    };
  }

  /**
   * Summary table: one row per round, one column per player, the game total underneath
   * (leaders in gold). Used for the final standings and the history screen.
   */
  function summaryTable(game) {
    var table = el('table', 'scores summary');
    var hr = table.createTHead().insertRow();
    hr.appendChild(el('th', '', ''));
    game.players.forEach(function (p) { hr.appendChild(el('th', 'num', p.displayName)); });
    var body = table.createTBody();
    game.rounds.forEach(function (r, i) {
      var row = body.insertRow();
      var th = el('th', '', 'Round ' + (i + 1)); th.scope = 'row';
      row.appendChild(th);
      game.players.forEach(function (p) { row.appendChild(el('td', 'num', String(sumRound(r, p.username)))); });
    });
    var foot = table.createTFoot().insertRow();
    foot.appendChild(el('th', '', 'Total'));
    var totals = game.players.map(function (p) {
      return game.rounds.reduce(function (s, r) { return s + sumRound(r, p.username); }, 0);
    });
    var best = Math.max.apply(null, totals.concat([0]));
    totals.forEach(function (t) { foot.appendChild(el('td', 'num' + (t === best && t > 0 ? ' leader' : ''), String(t))); });
    return table;
  }

  /** Ranked standings (equal totals share a rank). */
  function standings(game) {
    var list = game.players.map(function (p) {
      return { name: p.displayName, total: game.rounds.reduce(function (s, r) { return s + sumRound(r, p.username); }, 0) };
    });
    list.sort(function (a, b) { return b.total - a.total; });
    var rank = 0, prev = null;
    list.forEach(function (e, i) { if (prev === null || e.total !== prev) rank = i + 1; prev = e.total; e.rank = rank; });
    return list;
  }

  window.ScoreEditor = { create: create, summaryTable: summaryTable, standings: standings };
})();
