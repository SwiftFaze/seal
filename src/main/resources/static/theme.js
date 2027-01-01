// The theme follows Windows until the switch in the bar chooses one. Loaded before the first paint.
(function () {
  'use strict';
  var KEY = 'seal.theme';
  var root = document.documentElement;
  try {
    var saved = localStorage.getItem(KEY);
    if (saved === 'dark' || saved === 'light') root.dataset.theme = saved;
  } catch (e) { /* storage blocked: follow Windows */ }

  document.addEventListener('click', function (event) {
    if (!event.target.closest('.theme-switch')) return;
    var light = root.dataset.theme ? root.dataset.theme === 'light' : matchMedia('(prefers-color-scheme: light)').matches;
    root.dataset.theme = light ? 'dark' : 'light';
    try { localStorage.setItem(KEY, root.dataset.theme); } catch (e) { /* this page only */ }
    document.dispatchEvent(new Event('seal:theme'));
  });
})();
