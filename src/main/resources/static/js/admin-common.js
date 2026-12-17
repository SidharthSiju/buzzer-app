(function () {
  'use strict';

  /*
   * Shared by both admin pages (buzzer admin: admin.html, scorer admin: scorer.html):
   * login check and role routing, REST calls, display screen buttons, log out, profile photos,
   * and the player account manager (used on the buzzer admin page only: the scorer can't manage accounts).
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

  var PAGES = { buzzer: '/admin.html', scorer: '/scorer.html' };
  var leaving = false;

  function token() { return load('adminToken'); }

  function goToLogin() {
    if (leaving) return;
    leaving = true;
    store('adminToken', null);
    store('adminRole', null);
    window.location.replace('/');
  }

  /** Admin REST call. 401 => back to the login page. */
  function api(method, url, data) {
    var opts = { method: method, headers: { 'X-Admin-Token': token() || '' } };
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

  /**
   * Checks the stored admin login. Resolves if it's valid and for this page's kind of admin;
   * otherwise sends the browser to the login page or to the other admin's page.
   */
  function requireRole(role) {
    if (!token()) { goToLogin(); return new Promise(function () {}); }
    return api('GET', '/api/admin/session').then(function (s) {
      store('adminRole', s.role);
      if (s.role !== role) {
        leaving = true;
        window.location.replace(PAGES[s.role] || '/');
        return new Promise(function () {});
      }
      return s;
    }, function (err) {
      if (!leaving) goToLogin();
      throw err;
    });
  }

  // ------------------------------------------------------------ display screen

  /** Gets a read-only display token; the display page can watch the game but not change it. */
  function displayUrl() {
    return api('POST', '/api/admin/display-token').then(function (b) {
      return window.location.origin + '/display.html#t=' + encodeURIComponent(b.displayToken);
    });
  }

  /**
   * The standings reveal, opened with a read-only display token: the final standings of a finished game,
   * or (with afterRound) the standings after that round of a game that may still be on.
   */
  function standingsUrl(gameId, afterRound) {
    return api('POST', '/api/admin/display-token').then(function (b) {
      // ?open= makes every click load the page afresh, even when the standings window is already open
      return window.location.origin + '/standings.html?open=' + Date.now() + '#t=' + encodeURIComponent(b.displayToken)
        + '&game=' + encodeURIComponent(gameId) + (afterRound ? '&after=' + afterRound : '');
    });
  }

  /**
   * Opens the standings reveal in its own window (opened inside the click so pop-up blockers allow it).
   * ready: optional function returning a promise to wait for first (e.g. saving the points just typed).
   */
  function openStandings(gameId, afterRound, ready) {
    var win = window.open('about:blank', 'buzzer-standings');
    return Promise.resolve(ready ? ready() : null).then(function () {
      return standingsUrl(gameId, afterRound);
    }).then(function (url) {
      if (win && !win.closed) win.location.href = url; else window.location.href = url;
    }).catch(function (err) {
      if (win && !win.closed) win.close();
      alert(err.message);
    });
  }

  function initDisplayButtons() {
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
  }

  function initLogout(beforeLeave) {
    $('logoutBtn').addEventListener('click', function () {
      var t = token();
      if (beforeLeave) beforeLeave();
      fetch('/api/auth/admin/logout', { method: 'POST', headers: { 'X-Admin-Token': t || '' } })
        .catch(function () { /* ignore */ })
        .then(goToLogin);
    });
  }

  // ---------------------------------------------------------- player accounts

  /**
   * Wires up the "Add a player account" form (with an optional profile photo) and the account list.
   * Buzzer admin only.
   * @param onLoaded optional callback(list) after every reload
   * @return { reload: function }
   */
  function initAccounts(onLoaded) {
    var justCreated = null;
    var newPhoto = null; // data URL of the photo picked in the form, already shrunk

    $('newPhotoInput').addEventListener('change', function () {
      var file = this.files && this.files[0];
      this.value = ''; // so picking the same file again still fires "change"
      if (!file) return;
      $('addError').textContent = '';
      preparePhoto(file).then(function (dataUrl) {
        newPhoto = dataUrl;
        showFormPhoto();
      }).catch(function (err) { $('addError').textContent = err.message; });
    });
    $('newPhotoClear').addEventListener('click', function () { newPhoto = null; showFormPhoto(); });

    function showFormPhoto() {
      var box = $('newPhotoPreview');
      box.textContent = '';
      box.appendChild(newPhoto ? avatarEl(newPhoto, '', 'avatar xl') : avatarEl(null, $('newDisplayName').value || $('newUsername').value || '?', 'avatar xl'));
      $('newPhotoClear').classList.toggle('hidden', !newPhoto);
      $('newPhotoLabel').textContent = newPhoto ? 'Change photo' : 'Add a photo';
    }
    ['newUsername', 'newDisplayName'].forEach(function (id) {
      $(id).addEventListener('input', function () { if (!newPhoto) showFormPhoto(); });
    });
    showFormPhoto();

    $('addForm').addEventListener('submit', function (ev) {
      ev.preventDefault();
      var username = $('newUsername').value.trim();
      var displayName = $('newDisplayName').value.trim();
      var password = $('newPassword').value;
      $('addError').textContent = '';
      $('addOk').textContent = '';
      $('addBtn').disabled = true;
      api('POST', '/api/admin/accounts', { username: username, displayName: displayName, password: password, photo: newPhoto })
        .then(function (acc) {
          $('addOk').textContent = 'Created "' + acc.username + '"' + (acc.photoUrl ? ' with a profile photo.' : '.');
          justCreated = acc.username;
          $('newUsername').value = '';
          $('newDisplayName').value = '';
          $('newPassword').value = '';
          newPhoto = null;
          showFormPhoto();
          reload();
        })
        .catch(function (err) { $('addError').textContent = err.message; })
        .then(function () { $('addBtn').disabled = false; });
    });

    function reload() {
      return api('GET', '/api/admin/accounts')
        .then(function (list) {
          $('accountError').textContent = '';
          render(list);
          if (onLoaded) onLoaded(list);
          return list;
        })
        .catch(function (err) { $('accountError').textContent = err.message; });
    }

    function render(list) {
      var box = $('accountList');
      box.textContent = '';
      $('accountCount').textContent = list.length;
      $('accountEmpty').classList.toggle('hidden', list.length > 0);
      list.forEach(function (a) {
        var row = document.createElement('div'); row.className = 'account';
        if (a.username === justCreated) row.classList.add('arrive');

        var who = document.createElement('div'); who.className = 'who';
        var pic = avatarEl(a.photoUrl, a.displayName, 'avatar md');
        var dot = document.createElement('span'); dot.className = 'dot' + (a.online ? ' on' : '');
        dot.title = a.online ? 'Logged in to the buzzer now' : 'Not logged in';
        var name = document.createElement('strong'); name.textContent = a.displayName;
        var user = document.createElement('span'); user.className = 'muted'; user.textContent = '@' + a.username;
        who.appendChild(pic); who.appendChild(dot); who.appendChild(name); who.appendChild(user);

        // change / remove the photo later (it shows on the display from the player's next login)
        var photoInput = document.createElement('input');
        photoInput.type = 'file'; photoInput.accept = 'image/jpeg,image/png'; photoInput.hidden = true;
        var photoBtn = document.createElement('button'); photoBtn.className = 'small';
        photoBtn.textContent = a.photoUrl ? 'Change photo' : 'Add photo';
        photoBtn.addEventListener('click', function () { photoInput.click(); });
        photoInput.addEventListener('change', function () {
          var file = photoInput.files && photoInput.files[0];
          if (!file) return;
          preparePhoto(file)
            .then(function (dataUrl) { return api('PUT', '/api/admin/accounts/' + encodeURIComponent(a.username) + '/photo', { photo: dataUrl }); })
            .then(reload)
            .catch(function (err) { alert(err.message); });
        });
        var removePhoto = null;
        if (a.photoUrl) {
          removePhoto = document.createElement('button'); removePhoto.className = 'small'; removePhoto.textContent = 'Remove photo';
          removePhoto.addEventListener('click', function () {
            if (!confirm('Remove ' + a.displayName + '\'s photo?')) return;
            api('DELETE', '/api/admin/accounts/' + encodeURIComponent(a.username) + '/photo')
              .then(reload)
              .catch(function (err) { alert(err.message); });
          });
        }

        var reset = document.createElement('button'); reset.className = 'small'; reset.textContent = 'Reset password';
        reset.addEventListener('click', function () {
          var pw = prompt('New password for ' + a.username + ' (at least 6 characters):', '');
          if (pw === null) return;
          api('POST', '/api/admin/accounts/' + encodeURIComponent(a.username) + '/password', { password: pw })
            .then(function () { alert('Password for "' + a.username + '" is now: ' + pw); })
            .catch(function (err) { alert(err.message); });
        });

        var del = document.createElement('button'); del.className = 'small danger'; del.textContent = 'Delete';
        del.addEventListener('click', function () {
          if (!confirm('Delete the account "' + a.username + '"? They will be logged out of the buzzer.')) return;
          api('DELETE', '/api/admin/accounts/' + encodeURIComponent(a.username))
            .then(reload)
            .catch(function (err) { alert(err.message); });
        });

        row.appendChild(who); row.appendChild(photoBtn); if (removePhoto) row.appendChild(removePhoto);
        row.appendChild(reset); row.appendChild(del); row.appendChild(photoInput);
        box.appendChild(row);
      });
      justCreated = null;
    }

    return { reload: reload };
  }

  // ---------------------------------------------------------- profile photos

  var PHOTO_PX = 512; // the server crops/shrinks again to 256 px; 512 keeps it sharp on big screens

  /**
   * Reads a picked image, crops it to a centred square and shrinks it to a JPEG data URL, so phones
   * don't upload 5 MB camera photos. Resolves with the data URL; rejects with a readable Error.
   */
  function preparePhoto(file) {
    return new Promise(function (resolve, reject) {
      if (!/^image\//.test(file.type)) { reject(new Error('Pick an image file (JPEG or PNG).')); return; }
      if (file.size > 20 * 1024 * 1024) { reject(new Error('That photo is too large. Pick one under 20 MB.')); return; }
      var url = URL.createObjectURL(file);
      var img = new Image();
      img.onload = function () {
        URL.revokeObjectURL(url);
        var side = Math.min(img.naturalWidth, img.naturalHeight);
        if (!side) { reject(new Error('That photo couldn\'t be read.')); return; }
        var out = Math.min(PHOTO_PX, side);
        var canvas = document.createElement('canvas');
        canvas.width = out; canvas.height = out;
        var ctx = canvas.getContext('2d');
        ctx.fillStyle = '#fff';
        ctx.fillRect(0, 0, out, out);
        ctx.imageSmoothingQuality = 'high';
        ctx.drawImage(img, (img.naturalWidth - side) / 2, (img.naturalHeight - side) / 2, side, side, 0, 0, out, out);
        resolve(canvas.toDataURL('image/jpeg', 0.88));
      };
      img.onerror = function () {
        URL.revokeObjectURL(url);
        reject(new Error('This photo format can\'t be read here. Use a JPEG or PNG.'));
      };
      img.src = url;
    });
  }

  /** A round profile picture, or the player's initials when there's no photo. */
  function avatarEl(url, name, cls) {
    var el;
    if (url) {
      el = document.createElement('img');
      el.src = url;
      el.alt = '';
      el.loading = 'lazy';
    } else {
      el = document.createElement('span');
      el.textContent = initials(name);
      el.setAttribute('aria-hidden', 'true');
    }
    el.className = (cls || 'avatar') + (url ? '' : ' initials');
    return el;
  }

  function initials(name) {
    var parts = String(name || '?').trim().split(/\s+/);
    return ((parts[0] || '?').charAt(0) + (parts.length > 1 ? parts[parts.length - 1].charAt(0) : '')).toUpperCase();
  }

  window.AdminCommon = {
    token: token,
    api: api,
    goToLogin: goToLogin,
    requireRole: requireRole,
    pageFor: function (role) { return PAGES[role] || '/'; },
    initDisplayButtons: initDisplayButtons,
    openStandings: openStandings,
    avatarEl: avatarEl,
    initLogout: initLogout,
    initAccounts: initAccounts
  };
})();
