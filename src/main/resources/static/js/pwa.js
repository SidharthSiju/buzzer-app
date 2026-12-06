(function () {
  'use strict';

  // ---------------------------------------------------------- service worker
  // Only works on https:// or http://localhost (browsers refuse it on plain http LAN addresses).
  if ('serviceWorker' in navigator) {
    window.addEventListener('load', function () {
      navigator.serviceWorker.register('/sw.js').catch(function () { /* not supported here: app still works */ });
    });
  }

  // ------------------------------------------------------------ install app
  var installBox = document.getElementById('installBox');
  if (!installBox) return; // only the login page offers installing

  var installBtn = document.getElementById('installBtn');
  var installHint = document.getElementById('installHint');
  var deferredPrompt = null;

  var standalone = window.matchMedia('(display-mode: standalone)').matches || window.navigator.standalone === true;
  if (standalone) return; // already installed

  // Chrome, Edge, Samsung Internet: the browser tells us when it can install
  window.addEventListener('beforeinstallprompt', function (ev) {
    ev.preventDefault();
    deferredPrompt = ev;
    installBtn.classList.remove('hidden');
    installHint.classList.add('hidden');
    installBox.classList.remove('hidden');
  });

  installBtn.addEventListener('click', function () {
    if (!deferredPrompt) return;
    deferredPrompt.prompt();
    deferredPrompt.userChoice.then(function () {
      deferredPrompt = null;
      installBox.classList.add('hidden');
    });
  });

  window.addEventListener('appinstalled', function () {
    installBox.classList.add('hidden');
  });

  // iPhone / iPad Safari has no install button: explain the Share-menu route instead
  var ua = navigator.userAgent;
  var isIos = /iPhone|iPad|iPod/.test(ua) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  if (isIos) {
    installHint.textContent = 'To add this to your home screen, tap the Share button, then “Add to Home Screen”.';
    installHint.classList.remove('hidden');
    installBtn.classList.add('hidden');
    installBox.classList.remove('hidden');
  }
})();
