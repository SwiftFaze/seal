// The player deck, the waveforms, and dragging tracks into order. The deck lives outside #page, which is all that
// htmx swaps, so playback carries on from page to page.
(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var deck = $('deck');
  var a = $('audio-a');
  var b = $('audio-b');
  var info = {};          // version id -> what the deck draws
  var playing = null;     // the version on side A
  var other = null;       // the version on side B while comparing
  var side = 'a';
  var queue = [];

  function live() { return side === 'a' ? a : b; }
  function shownId() { return side === 'a' ? playing : other; }

  function clock(seconds) {
    var whole = Math.max(0, Math.floor(seconds || 0));
    return Math.floor(whole / 60) + ':' + String(whole % 60).padStart(2, '0');
  }

  function load(id) {
    if (info[id]) return Promise.resolve(info[id]);
    return fetch('/versions/' + id + '/info').then(function (response) {
      if (!response.ok) throw new Error('No version ' + id);
      return response.json();
    }).then(function (data) { info[id] = data; return data; });
  }

  // ---- Playing

  function start(audio) {
    audio.play().catch(function (error) {
      // A newer play or pause overtook this one; anything else is worth saying.
      if (error.name !== 'AbortError') $('deck-file').textContent = "This file can't be played.";
    });
  }

  function play(id, at) {
    id = String(id);
    endCompare();
    if (playing !== id) {
      playing = id;
      a.src = '/versions/' + id + '/audio';
    }
    if (at !== undefined) a.currentTime = at;
    start(a);
    deck.hidden = false;
    describe();
  }

  function toggle(id) {
    if (id === undefined || shownId() === String(id)) {
      if (live().paused) resume(); else pause();
    } else {
      play(id);
    }
  }

  function resume() {
    if (other) { b.currentTime = Math.min(a.currentTime, b.duration || Infinity); start(b); }
    start(a);
  }

  function pause() { a.pause(); b.pause(); }

  function seek(seconds) {
    a.currentTime = seconds;
    if (other) b.currentTime = seconds;
    draw();
  }

  function close() {
    pause();
    endCompare();
    a.removeAttribute('src');
    a.load();
    playing = null;
    queue = [];
    deck.hidden = true;
    draw();
  }

  // ---- Comparing: both versions run together and only one is heard, so switching never loses the place.

  function compare(id, withId) {
    var from = playing === String(withId) ? a.currentTime : 0;
    queue = [];
    play(withId, from);
    other = String(id);
    b.src = '/versions/' + id + '/audio';
    b.currentTime = from;
    b.muted = true;
    start(b);
    $('deck-compare').hidden = false;
    hear('b');
  }

  function hear(which) {
    side = which;
    var from = which === 'a' ? b : a;
    var to = live();
    if (Math.abs(from.currentTime - to.currentTime) > 0.05) to.currentTime = from.currentTime;
    a.muted = which !== 'a';
    b.muted = which !== 'b';
    $('deck-a').setAttribute('aria-pressed', String(which === 'a'));
    $('deck-b').setAttribute('aria-pressed', String(which === 'b'));
    describe();
  }

  function endCompare() {
    if (!other) return;
    other = null;
    side = 'a';
    a.muted = false;
    b.pause();
    b.removeAttribute('src');
    b.load();
    $('deck-compare').hidden = true;
  }

  // ---- What the deck says

  function describe() {
    var id = shownId();
    if (!id) return;
    load(id).then(function (data) {
      if (shownId() !== id) return;
      $('deck-title').textContent = data.track;
      $('deck-title').href = data.trackId ? '/tracks/' + data.trackId + '?version=' + id : '/unsorted';
      $('deck-file').textContent = data.fileName;
      $('deck-length').textContent = clock(data.seconds);
      var at = queue.indexOf(playing);
      $('deck-previous').hidden = $('deck-next').hidden = at < 0;
      $('deck-previous').disabled = at <= 0;
      $('deck-next').disabled = at < 0 || at === queue.length - 1;
      draw();
    }).catch(function () { $('deck-file').textContent = "This version isn't here any more."; });
  }

  function step(by) {
    var next = queue[queue.indexOf(playing) + by];
    if (next) play(next, 0);
  }

  // ---- Waveforms

  function paint(canvas, peaks, share) {
    var width = canvas.clientWidth;
    var height = canvas.clientHeight;
    if (!width || !height) return;
    var scale = window.devicePixelRatio || 1;
    if (canvas.width !== Math.round(width * scale) || canvas.height !== Math.round(height * scale)) {
      canvas.width = Math.round(width * scale);
      canvas.height = Math.round(height * scale);
    }
    var pen = canvas.getContext('2d');
    var style = getComputedStyle(canvas);
    var red = style.getPropertyValue('--red');
    var rest = style.getPropertyValue('--line-strong');
    pen.setTransform(scale, 0, 0, scale, 0, 0);
    pen.clearRect(0, 0, width, height);
    var bars = Math.floor(width / 3);
    for (var i = 0; i < bars; i++) {
      var from = Math.floor(i * peaks.length / bars);
      var to = Math.max(from + 1, Math.floor((i + 1) * peaks.length / bars));
      var loudest = 0;
      for (var j = from; j < to; j++) loudest = Math.max(loudest, peaks[j]);
      var tall = Math.max(1, loudest / 100 * height);
      pen.fillStyle = i / bars < share ? red : rest;
      pen.fillRect(i * 3, (height - tall) / 2, 2, tall);
    }
  }

  function slider(canvas, now, length) {
    canvas.setAttribute('aria-valuemax', String(Math.round(length)));
    canvas.setAttribute('aria-valuenow', String(Math.round(now)));
    canvas.setAttribute('aria-valuetext', clock(now) + ' of ' + clock(length));
  }

  function page() {
    var box = document.querySelector('.listen');
    if (!box) return null;
    if (!box.peaks) box.peaks = box.dataset.peaks.split(',').map(Number);
    return { id: box.dataset.version, seconds: Number(box.dataset.seconds), peaks: box.peaks, canvas: $('listen-wave') };
  }

  function draw() {
    var id = shownId();
    var now = live().currentTime;
    if (id && info[id]) {
      paint($('deck-wave'), info[id].peaks, now / info[id].seconds);
      slider($('deck-wave'), now, info[id].seconds);
      $('deck-time').textContent = clock(now);
    }
    var here = page();
    if (here) {
      var mine = here.id === id ? now : (Number(here.canvas.dataset.at) || 0);
      paint(here.canvas, here.peaks, mine / here.seconds);
      slider(here.canvas, mine, here.seconds);
    }
    var paused = live().paused;
    $('deck-play').textContent = paused ? 'Play' : 'Pause';
    $('deck-play').setAttribute('aria-label', paused ? 'Play' : 'Pause');
    document.querySelectorAll('.play').forEach(function (button) {
      var on = button.dataset.play === id && !paused;
      button.classList.toggle('playing', on);
      button.textContent = on ? 'Pause' : 'Play';
    });
  }

  function tick() {
    if (!live().paused) draw();
    requestAnimationFrame(tick);
  }

  function at(canvas, event, seconds) {
    var box = canvas.getBoundingClientRect();
    return Math.min(1, Math.max(0, (event.clientX - box.left) / box.width)) * seconds;
  }

  // Clicking the track's waveform goes there, and offers that moment to the note being written.
  function goTo(here, seconds) {
    if (here.id === shownId()) seek(seconds); else here.canvas.dataset.at = seconds;
    pinNote(seconds);
    draw();
  }

  function pinNote(seconds) {
    var field = $('note-seconds');
    if (!field) return;
    var button = $('note-moment');
    field.form.hidden = false;
    document.querySelector('.note-hint').hidden = true;
    field.value = seconds === null ? '' : seconds.toFixed(2);
    button.textContent = seconds === null ? 'Whole track' : 'At ' + clock(seconds);
    button.setAttribute('aria-pressed', String(seconds !== null));
  }

  // ---- Track order

  function sendOrder(list) {
    var order = Array.prototype.map.call(list.children, function (row) { return row.dataset.id; });
    window.htmx.ajax('POST', list.dataset.order, {
      source: list, target: '#page', select: '#page', swap: 'outerHTML', values: { order: order.join(',') }
    });
  }

  var dragged = null;

  document.addEventListener('dragstart', function (event) {
    var row = event.target.closest ? event.target.closest('.order > li[draggable="true"]') : null;
    if (!row || !document.body.classList.contains('editing')) return;
    dragged = row;
    row.classList.add('dragged');
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', row.dataset.id);
  });

  document.addEventListener('dragover', function (event) {
    if (!dragged) return;
    var row = event.target.closest('.order > li');
    if (!row || row.parentNode !== dragged.parentNode) return;
    event.preventDefault();
    if (row === dragged) return;
    var box = row.getBoundingClientRect();
    row.parentNode.insertBefore(dragged, event.clientY > box.top + box.height / 2 ? row.nextSibling : row);
  });

  document.addEventListener('drop', function (event) { if (dragged) event.preventDefault(); });

  document.addEventListener('dragend', function () {
    if (!dragged) return;
    var list = dragged.parentNode;
    dragged.classList.remove('dragged');
    dragged = null;
    if (list) sendOrder(list);
  });

  // ---- Kanban: dropping a card on a column moves the track to that stage

  var card = null;

  function columnUnder(event) {
    var column = card && event.target.closest ? event.target.closest('.column') : null;
    return column && column !== card.closest('.column') ? column : null;
  }

  function mark(column) {
    document.querySelectorAll('.column.over').forEach(function (old) { if (old !== column) old.classList.remove('over'); });
    if (column) column.classList.add('over');
  }

  document.addEventListener('dragstart', function (event) {
    card = event.target.closest ? event.target.closest('.card[draggable="true"]') : null;
    if (!card) return;
    card.classList.add('dragged');
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', card.dataset.name);
  });

  document.addEventListener('dragover', function (event) {
    if (!card) return;
    var column = columnUnder(event);
    mark(column);
    if (column) event.preventDefault();
  });

  document.addEventListener('drop', function (event) {
    var column = columnUnder(event);
    if (!column) return;
    event.preventDefault();
    var stage = column.dataset.stage;
    var release = column.dataset.release;
    var question = release
      ? 'Release ' + card.dataset.name + '? This closes it for good.'
      : 'Close ' + card.dataset.name + '? From then on it counts as released, and reopening it takes a reason.';
    if (!stage && !window.confirm(question)) return;
    window.htmx.ajax('POST', release ? '/projects/' + release + '/release' : '/tracks/' + card.dataset.id + '/move', {
      source: column, target: '#page', select: '#page', swap: 'outerHTML', values: stage ? { stage: stage } : {}
    });
  });

  document.addEventListener('dragend', function () {
    if (!card) return;
    card.classList.remove('dragged');
    card = null;
    mark(null);
  });

  // ---- View and edit. Both live on <body>, which htmx never swaps, so they survive a saved form.

  var VIEW = 'seal.view';
  var editedPage = null;

  function setEditing(on) {
    editedPage = on ? window.location.pathname : null;
    document.body.classList.toggle('editing', on);
  }

  function setView(name) {
    document.body.classList.toggle('as-kanban', name === 'kanban');
    try { localStorage.setItem(VIEW, name); } catch (e) { /* this page only */ }
    showView();
  }

  function showView() {
    var name = document.body.classList.contains('as-kanban') ? 'kanban' : 'list';
    document.querySelectorAll('[data-view]').forEach(function (button) {
      button.setAttribute('aria-pressed', String(button.dataset.view === name));
    });
  }

  try { document.body.classList.toggle('as-kanban', localStorage.getItem(VIEW) === 'kanban'); } catch (e) { /* a list */ }
  showView();
  document.addEventListener('htmx:afterSettle', function () {
    if (editedPage && editedPage !== window.location.pathname) setEditing(false);
    showView();
  });

  // ---- Everything clickable

  document.addEventListener('click', function (event) {
    var button = event.target.closest('button, canvas');
    if (!button) return;
    var data = button.dataset;
    if (data.edit !== undefined) {
      setEditing(!document.body.classList.contains('editing'));
    } else if (data.view) {
      setView(data.view);
    } else if (data.queue) {
      queue = data.queue.split(',');
      play(queue[0], 0);
    } else if (data.compare) {
      compare(data.compare, data.with);
    } else if (data.play) {
      if (data.at !== undefined) { queue = []; play(data.play, Number(data.at)); }
      else playButton(data.play);
    } else if (data.move) {
      move(button.closest('li'), Number(data.move));
    } else if (data.embed) {
      embed(button);
    } else if (button.id === 'note-moment') {
      var here = page();
      if (button.getAttribute('aria-pressed') === 'true') pinNote(null);
      else pinNote(here && here.id === shownId() ? live().currentTime : Number(here.canvas.dataset.at) || 0);
    } else if (button.id === 'listen-wave') {
      goTo(page(), at(button, event, page().seconds));
    } else if (button.id === 'deck-wave' && info[shownId()]) {
      seek(at(button, event, info[shownId()].seconds));
    }
  });

  function playButton(id) {
    var here = page();
    var fresh = shownId() !== id;
    if (fresh && queue.indexOf(id) < 0) queue = [];
    if (fresh && here && here.id === id && here.canvas.dataset.at) play(id, Number(here.canvas.dataset.at));
    else toggle(id);
  }

  function move(row, by) {
    var list = row.parentNode;
    var neighbour = by < 0 ? row.previousElementSibling : row.nextElementSibling;
    if (!neighbour) return;
    list.insertBefore(row, by < 0 ? neighbour : neighbour.nextSibling);
    sendOrder(list);
  }

  function embed(button) {
    var frame = document.createElement('iframe');
    frame.src = button.dataset.embed;
    frame.title = button.dataset.title;
    frame.allow = 'encrypted-media; fullscreen; picture-in-picture';
    // YouTube refuses to play for a page that sends no referrer at all.
    frame.referrerPolicy = 'strict-origin-when-cross-origin';
    button.replaceWith(frame);
  }

  // htmx reads a boosted link's address once, but this one changes with what plays, so it asks for the page itself.
  $('deck-title').addEventListener('click', function (event) {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    window.htmx.ajax('GET', this.getAttribute('href'), { source: this, target: '#page', select: '#page', swap: 'outerHTML' });
  });
  $('deck-play').addEventListener('click', function () { toggle(); });
  $('deck-close').addEventListener('click', close);
  $('deck-previous').addEventListener('click', function () { step(-1); });
  $('deck-next').addEventListener('click', function () { step(1); });
  $('deck-a').addEventListener('click', function () { hear('a'); });
  $('deck-b').addEventListener('click', function () { hear('b'); });
  $('deck-volume').addEventListener('input', function () { a.volume = b.volume = Number(this.value); });

  a.addEventListener('ended', function () { if (!other) step(1); });
  [a, b].forEach(function (audio) {
    ['play', 'pause', 'seeked', 'loadedmetadata', 'ended'].forEach(function (name) { audio.addEventListener(name, draw); });
    audio.addEventListener('error', function () {
      if (audio.getAttribute('src') && audio === live()) $('deck-file').textContent = "This file can't be played.";
    });
  });

  // Space plays and pauses, unless something that uses it has the focus.
  document.addEventListener('keydown', function (event) {
    var wave = event.target.closest && event.target.closest('.wave');
    if (wave && (event.key === 'ArrowLeft' || event.key === 'ArrowRight')) {
      event.preventDefault();
      var by = event.key === 'ArrowLeft' ? -5 : 5;
      var here = page();
      if (wave.id === 'listen-wave') {
        var from = here.id === shownId() ? live().currentTime : Number(here.canvas.dataset.at) || 0;
        goTo(here, Math.min(here.seconds, Math.max(0, from + by)));
      } else if (info[shownId()]) {
        seek(Math.min(info[shownId()].seconds, Math.max(0, live().currentTime + by)));
      }
    } else if (event.key === ' ' && playing && !event.target.closest('input, textarea, select, button, summary, a, iframe')) {
      event.preventDefault();
      toggle();
    }
  });

  // Capture phase, so htmx never sees a form whose question was answered with no.
  document.addEventListener('submit', function (event) {
    var question = event.target.dataset.confirm;
    if (question && !window.confirm(question)) {
      event.preventDefault();
      event.stopPropagation();
    }
  }, true);

  // Links start at the top of the next page; a form leaves you where you were.
  document.addEventListener('htmx:afterSwap', function (event) {
    var source = event.detail.requestConfig && event.detail.requestConfig.elt;
    if (source && source.tagName === 'A') window.scrollTo(0, 0);
  });
  document.addEventListener('htmx:afterSettle', draw);
  document.addEventListener('htmx:sendError', function () {
    window.alert("Seal isn't running. Start it again from the Start menu.");
  });
  document.addEventListener('seal:theme', draw);
  window.addEventListener('resize', draw);

  draw();
  tick();
})();
