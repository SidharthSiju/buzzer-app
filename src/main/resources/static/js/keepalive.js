(function () {
  'use strict';

  /*
   * Keeps a free Render instance awake while the admin page or the display screen is open.
   * Render spins a free web service down after 15 minutes without incoming HTTP requests,
   * so this POSTs /api/ping every 10 minutes. If a ping fails (Wi-Fi blip, server restarting)
   * it retries after 1 minute instead of waiting another 10, and it pings straight away when
   * a sleeping laptop / hidden tab comes back, because browsers pause timers while asleep.
   */
  var INTERVAL_MS = 10 * 60 * 1000;
  var RETRY_MS = 60 * 1000;

  var timer = null;
  var running = false;
  var onStatus = function () {};

  function ping() {
    fetch('/api/ping', { method: 'POST', cache: 'no-store' })
      .then(function (res) {
        if (!res.ok) throw new Error('HTTP ' + res.status);
        onStatus(true);
        schedule(INTERVAL_MS);
      })
      .catch(function () {
        onStatus(false);
        schedule(RETRY_MS);
      });
  }

  function schedule(ms) {
    clearTimeout(timer);
    if (running) timer = setTimeout(ping, ms);
  }

  document.addEventListener('visibilitychange', function () {
    if (running && document.visibilityState === 'visible') ping();
  });

  window.BuzzerKeepAlive = {
    /** @param statusCallback optional function(ok) called after every ping */
    start: function (statusCallback) {
      onStatus = statusCallback || function () {};
      running = true;
      ping();
    },
    stop: function () {
      running = false;
      clearTimeout(timer);
      timer = null;
    }
  };
})();
