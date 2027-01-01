// The small label that follows the pointer over a graph. What it says is in data-tip, or worked out from a drawing.
(function () {
  'use strict';

  var drawing = window.Contour;
  var tip = document.getElementById('tip');
  var over = null;

  /** A day of a project's graph, as the year's calendar writes it. */
  function dayOf(canvas, after) {
    var first = canvas.dataset.from.split('-').map(Number);
    var day = new Date(first[0], first[1] - 1, first[2] + after);
    var options = { weekday: 'short', day: 'numeric', month: 'short' };
    if (day.getFullYear() !== new Date().getFullYear()) options.year = 'numeric';
    return day.toLocaleDateString('en-GB', options).replace(',', '');
  }

  var GRAPHS = {
    run: function (canvas, event) {
      var spot = drawing.onRun(canvas, event);
      return dayOf(canvas, spot.day) + '\n' + (spot.percent === null ? '' : spot.percent + '%, ') + 'planned ' + spot.planned + '%';
    },
    ring: function (canvas, event) {
      if (!canvas.dataset.version || drawing.state.marks) return '';
      var seconds = drawing.onRing(canvas, event).turn * Number(canvas.dataset.seconds);
      var section = drawing.sections().filter(function (s) { return s.start !== null && s.start <= seconds; }).pop();
      return drawing.clock(seconds) + (section ? '\n' + section.name : '');
    }
  };

  window.Tips = GRAPHS;    // player.js adds its own

  function hide() {
    tip.hidden = true;
    if (!over) return;
    over = null;
    drawing.state.day = null;
    drawing.draw();
  }

  function show(event) {
    var at = event.target.closest('[data-tip], canvas[data-draw="run"], canvas[data-draw="ring"], canvas[data-graph]');
    if (!at) return hide();
    if (over !== at) hide();
    var graph = GRAPHS[at.dataset.graph || at.dataset.draw];
    var words = graph ? graph(at, event) : at.dataset.tip;
    if (!words) return hide();
    over = at;
    if (tip.textContent !== words) tip.textContent = words;
    tip.hidden = false;
    var box = at.getBoundingClientRect();
    var x = graph ? event.clientX : box.left + box.width / 2;
    var y = graph ? event.clientY - 14 : box.top - 8;
    var left = Math.min(window.innerWidth - tip.offsetWidth - 8, Math.max(8, x - tip.offsetWidth / 2));
    // Above what it is about, or below when there is no room.
    var top = y - tip.offsetHeight;
    if (top < 8) top = graph ? event.clientY + 22 : box.bottom + 8;
    tip.style.transform = 'translate(' + Math.round(left) + 'px, ' + Math.round(top) + 'px)';
  }

  document.addEventListener('pointermove', show);
  document.addEventListener('pointerdown', show);
  document.documentElement.addEventListener('pointerleave', function (event) { if (event.pointerType !== 'touch') hide(); });
  window.addEventListener('scroll', hide, { passive: true });
  document.addEventListener('keydown', function (event) { if (event.key === 'Escape') hide(); });
  document.addEventListener('htmx:beforeSwap', hide);
})();
