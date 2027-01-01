// The player deck and everything clickable; contour.js does the drawing. The deck lives outside #page, which is all that
// htmx swaps, so playback carries on from page to page.
(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var drawing = window.Contour;
  var view = drawing.state;   // what the drawings show: the lane, to-do or moment that is picked
  var clock = drawing.clock;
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

  // ---- Showing where it is

  function paintDeck(peaks, share) {
    var canvas = $('deck-wave');
    var width = canvas.clientWidth;
    var height = canvas.clientHeight;
    if (!width || !height) return;
    var scale = window.devicePixelRatio || 1;
    if (canvas.width !== Math.round(width * scale) || canvas.height !== Math.round(height * scale)) {
      canvas.width = Math.round(width * scale);
      canvas.height = Math.round(height * scale);
    }
    var pen = canvas.getContext('2d');
    var colours = drawing.colours();
    pen.setTransform(scale, 0, 0, scale, 0, 0);
    pen.clearRect(0, 0, width, height);
    var bars = Math.floor(width / 3);
    for (var i = 0; i < bars; i++) {
      var from = Math.floor(i * peaks.length / bars);
      var to = Math.max(from + 1, Math.floor((i + 1) * peaks.length / bars));
      var loudest = 0;
      for (var j = from; j < to; j++) loudest = Math.max(loudest, peaks[j]);
      var tall = Math.max(1.5, loudest / 100 * height * 0.9);
      pen.fillStyle = i / bars < share ? colours.red : colours.strong;
      pen.fillRect(i * 3, (height - tall) / 2, 1.5, tall);
    }
  }

  function slider(canvas, now, length) {
    canvas.setAttribute('aria-valuemax', String(Math.round(length)));
    canvas.setAttribute('aria-valuenow', String(Math.round(now)));
    canvas.setAttribute('aria-valuetext', clock(now) + ' of ' + clock(length));
  }

  /** The track page's ring, when it has something to play. */
  function ring() {
    var canvas = $('ring');
    if (!canvas || !canvas.dataset.version) return null;
    return { canvas: canvas, id: canvas.dataset.version, seconds: Number(canvas.dataset.seconds), closed: canvas.dataset.closed === 'true' };
  }

  /** Where this page's track is: playing, or where it would start. */
  function where(here) {
    return here.id === shownId() ? live().currentTime : view.moment || 0;
  }

  function draw() {
    var id = shownId();
    var now = live().currentTime;
    var paused = live().paused;
    view.version = id;
    view.at = now;
    view.playing = !paused;
    if (id && info[id]) {
      paintDeck(info[id].peaks, now / info[id].seconds);
      slider($('deck-wave'), now, info[id].seconds);
      $('deck-time').textContent = clock(now) + ' / ' + clock(info[id].seconds);
    }
    var here = ring();
    if (here) slider(here.canvas, where(here), here.seconds);
    showButton($('deck-play'), !paused, '');
    document.querySelectorAll('[data-play]').forEach(function (button) {
      if (button.dataset.name) showButton(button, button.dataset.play === id && !paused, ' ' + button.dataset.name);
    });
    if ($('times-now')) $('times-now').textContent = clock(now);
    drawing.draw();
  }

  function showButton(button, on, name) {
    var label = (on ? 'Pause' : 'Play') + name;
    if (button.getAttribute('aria-label') === label && button.classList.contains('on') === on) return;
    button.classList.toggle('on', on);
    button.setAttribute('aria-label', label);
  }

  function tick() {
    if (live().paused) { ticking = false; return; }
    draw();
    requestAnimationFrame(tick);
  }
  var ticking = false;
  function follow() {
    draw();
    if (ticking || live().paused) return;
    ticking = true;
    requestAnimationFrame(tick);
  }

  function along(canvas, event, seconds) {
    var box = canvas.getBoundingClientRect();
    return Math.min(1, Math.max(0, (event.clientX - box.left) / box.width)) * seconds;
  }

  // ---- The lane in the sight on Now, and what is next on it

  function pick(id) {
    var docks = document.querySelectorAll('[data-dock]');
    if (!docks.length) return;
    var lanes = Array.prototype.slice.call(document.querySelectorAll('[data-pick="dock"] .lane'));
    var has = function (wanted) { return lanes.some(function (lane) { return lane.dataset.lane === wanted; }); };
    if (!has(id)) {
      var first = lanes.filter(function (lane) { return lane.dataset.focus === 'true'; })[0] ||
        lanes.filter(function (lane) { return lane.dataset.closed !== 'true'; })[0] || lanes[0];
      id = first ? first.dataset.lane : '';
    }
    view.picked = id;
    docks.forEach(function (dock) { dock.hidden = dock.dataset.dock !== id; });
    drawing.draw();
  }

  // ---- The ring: going to a moment, and pinning the next note to it

  function goTo(here, seconds) {
    if (here.id === shownId()) seek(seconds);
    pinNote(here, seconds);
  }

  function pinNote(here, seconds) {
    view.moment = seconds;
    if (seconds !== null) pickNote(null);
    var field = $('note-seconds');
    if (field) {
      field.value = seconds === null ? '' : seconds.toFixed(2);
      var words = seconds === null ? 'What do you hear?' : 'What do you hear at ' + clock(seconds) + '?';
      $('note-body').placeholder = words;
      $('note-body').setAttribute('aria-label', words);
    }
    draw();
  }

  function pickNote(id) {
    view.note = id;
    document.querySelectorAll('[data-moment]').forEach(function (button) {
      button.setAttribute('aria-pressed', String(button.dataset.moment === id));
    });
    drawing.draw();
  }

  /** A to-do or note was chosen: the sight goes there, and so does the track. */
  function goToNote(id) {
    var note = document.querySelector('[data-note="' + id + '"]');
    var here = ring();
    if (!note || !here) return;
    pinNote(here, null);
    var seconds = Number(note.dataset.at);
    if (here.id === shownId()) seek(seconds); else here.canvas.dataset.from = seconds;
    pickNote(id);
  }

  function clickRing(here, event) {
    var spot = drawing.onRing(here.canvas, event);
    var seconds = Math.min(spot.turn, 0.999) * here.seconds;
    delete here.canvas.dataset.from;
    if (view.marks) mark(here, seconds);
    else if (spot.note) goToNote(spot.note);
    else {
      goTo(here, seconds);
      if ($('note-body')) $('note-body').focus({ preventScroll: true });
    }
  }

  // ---- Setting where each section starts: one click on the ring per section

  function setMarks(marks) {
    view.marks = marks;
    view.hover = null;
    if (!$('times')) return drawing.draw();
    $('times').hidden = !marks;
    $('times-off').hidden = !!marks;
    if (marks) {
      $('times-name').textContent = drawing.sections()[marks.length].name;
      $('times-undo').hidden = marks.length < 2;
      showTimesButtons();
    }
    drawing.draw();
  }

  function showTimesButtons() {
    if (!view.marks || !$('times')) return;
    var playingHere = ring() && ring().id === shownId();
    $('times-here').hidden = !playingHere;
    $('times-listen').hidden = playingHere;
  }

  function mark(here, seconds) {
    var names = drawing.sections();
    var before = view.marks[view.marks.length - 1];
    if (seconds <= before + 0.5) {
      say(names[view.marks.length].name + ' has to start after ' + names[view.marks.length - 1].name + '.');
      return;
    }
    var marks = view.marks.concat(Math.round(seconds * 100) / 100);
    if (marks.length === names.length) sendMarks(marks); else setMarks(marks);
  }

  function sendMarks(marks) {
    var form = $('times');
    form.elements.starts.value = marks.join(',');
    form.requestSubmit();
  }

  // ---- Short messages at the bottom; a refusal stays longer

  function say(words) {
    var line = document.createElement('p');
    line.className = 'say';
    line.setAttribute('role', 'status');
    line.textContent = words;
    $('page').appendChild(line);
    fade();
  }

  function fade() {
    var lines = document.querySelectorAll('.say');
    lines.forEach(function (line, i) {
      if (i < lines.length - 1) line.remove();
      else if (!line.dataset.seen) {
        line.dataset.seen = 'yes';
        setTimeout(function () { line.remove(); }, line.classList.contains('problem') ? 9000 : 3600);
      }
    });
  }

  // ---- After every new page or saved form

  var path = null;

  function arrive() {
    if (path !== window.location.pathname) {
      sought = '';
      path = window.location.pathname;
      view.note = null;
      view.marks = null;
    }
    showExport();
    view.moment = null;
    if ($('find') && sought) { $('find').value = sought; find(sought); }
    if (view.marks) setMarks(null);
    var movable = document.querySelectorAll('.lanes[data-order] .lane');
    movable.forEach(function (lane) { lane.draggable = document.body.classList.contains('editing'); });
    pick(view.picked);
    if (wanted) goToNote(wanted);
    wanted = null;
    pickNote(view.note);
    fade();
    draw();
  }
  /** The export a vault row led to. The browser doesn't mark it itself when htmx changes the page. */
  function showExport() {
    var row = window.location.hash.indexOf('#export-') === 0 && $(window.location.hash.slice(1));
    if (!row) return;
    row.classList.add('found');
    row.scrollIntoView({ block: 'center' });
    window.history.replaceState(window.history.state, '', window.location.pathname);
  }
  var wanted = null;          // the to-do to show once its track's page is there

  // ---- Track order

  function sendOrder(list) {
    var order = Array.prototype.map.call(list.querySelectorAll('.lane'), function (row) { return row.dataset.lane; });
    window.htmx.ajax('POST', list.dataset.order, {
      source: list, target: '#page', select: '#page', swap: 'outerHTML', values: { order: order.join(',') }
    });
  }

  var dragged = null;

  document.addEventListener('dragstart', function (event) {
    var row = event.target.closest ? event.target.closest('.lane[draggable="true"]') : null;
    if (!row || !document.body.classList.contains('editing')) return;
    dragged = row;
    row.classList.add('dragged');
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', row.dataset.lane);
  });

  document.addEventListener('dragover', function (event) {
    if (!dragged) return;
    var row = event.target.closest('.lane');
    if (!row || row.parentNode !== dragged.parentNode) return;
    event.preventDefault();
    if (row === dragged) return;
    var box = row.getBoundingClientRect();
    row.parentNode.insertBefore(dragged, event.clientY > box.top + box.height / 2 ? row.nextSibling : row);
    drawing.draw();
  });

  document.addEventListener('drop', function (event) { if (dragged) event.preventDefault(); });

  document.addEventListener('dragend', function () {
    if (!dragged) return;
    var list = dragged.parentNode;
    dragged.classList.remove('dragged');
    dragged = null;
    if (list) sendOrder(list);
  });

  // ---- Editing is a class on <body>, which htmx never swaps, so it survives a saved form.

  var editedPage = null;

  function setEditing(on) {
    editedPage = on ? window.location.pathname : null;
    document.body.classList.toggle('editing', on);
    document.querySelectorAll('.lanes[data-order] .lane').forEach(function (lane) { lane.draggable = on; });
    draw();
  }

  document.addEventListener('htmx:afterSettle', function () {
    if (editedPage && editedPage !== window.location.pathname) setEditing(false);
    arrive();
  });

  // ---- Dialogs. A refused form keeps its dialog open, with the reason in it and everything you typed.

  document.addEventListener('htmx:beforeSwap', function (event) {
    var form = event.detail.requestConfig && event.detail.requestConfig.elt;
    var dialog = form && form.closest('dialog[open]');
    if (!dialog) return;
    var answer = new DOMParser().parseFromString(event.detail.xhr.responseText, 'text/html');
    var problem = answer.querySelector('.say.problem');
    if (!problem) return;
    event.detail.shouldSwap = false;
    var line = dialog.querySelector('.problem');
    line.textContent = problem.textContent;
    line.hidden = false;
  });

  function openDialog(button) {
    var dialog = $(button.dataset.open);
    // data-fill-name="..." puts that in the dialog's "name" field.
    Object.keys(button.dataset).forEach(function (key) {
      if (key.indexOf('fill') !== 0) return;
      var name = key.charAt(4).toLowerCase() + key.slice(5);
      dialog.querySelector('[name="' + name + '"]').value = button.dataset[key];
    });
    dialog.showModal();
  }

  // ---- Everything clickable

  document.addEventListener('click', function (event) {
    var link = event.target.closest('[data-goto]');
    if (link) wanted = link.dataset.goto;
    var button = event.target.closest('button, canvas');
    if (!button) return clickRow(event);
    var data = button.dataset;
    if (data.edit !== undefined) {
      setEditing(!document.body.classList.contains('editing'));
    } else if (data.open) {
      openDialog(button);
    } else if (data.close !== undefined) {
      button.closest('dialog').close();
    } else if (data.queue) {
      queue = data.queue.split(',');
      play(queue[0], 0);
    } else if (data.compare) {
      compare(data.compare, data.with);
    } else if (data.play) {
      playButton(data.play);
    } else if (data.move) {
      move(button.closest('.lane'), Number(data.move));
    } else if (data.moment) {
      goToNote(data.moment);
    } else if (button.id === 'ring' && ring()) {
      clickRing(ring(), event);
    } else if (button.id === 'deck-wave' && info[shownId()]) {
      seek(along(button, event, info[shownId()].seconds));
    } else if (button.id.indexOf('times-') === 0) {
      clickTimes(button.id);
    } else if (button.dataset.draw) {
      clickRow(event);
    }
  });

  function clickTimes(id) {
    if (id === 'times-start') { pinNote(ring(), null); pickNote(null); setMarks([0]); }
    if (id === 'times-stop') setMarks(null);
    if (id === 'times-undo') setMarks(view.marks.slice(0, -1));
    if (id === 'times-skip') sendMarks(view.marks);
    if (id === 'times-here') mark(ring(), live().currentTime);
  }

  // A lane on Now is picked; any other row opens what it is about.
  function clickRow(event) {
    if (event.target.closest('a, button, input, select, label, form, dialog')) return;
    var lane = event.target.closest('.lane');
    if (lane && lane.parentNode.dataset.pick === 'dock') return pick(lane.dataset.lane);
    var row = lane || event.target.closest('.vr.pick');
    if (row) row.querySelector('a').click();
  }

  document.addEventListener('focusin', function (event) {
    var lane = event.target.closest('[data-pick="dock"] .lane');
    if (lane && event.target.matches(':focus-visible')) pick(lane.dataset.lane);
  });

  document.addEventListener('pointermove', function (event) {
    if (!view.marks) return;
    var over = event.target.id === 'ring' ? drawing.onRing(event.target, event).turn : null;
    if (over !== view.hover) { view.hover = over; drawing.draw(); }
  });

  // The vault's search also finds tracks that are on a project.
  var sought = '';            // kept while the vault is sorted another way

  document.addEventListener('input', function (event) {
    if (event.target.id === 'find') find(event.target.value);
  });

  function find(text) {
    sought = text;
    var words = text.trim().toLowerCase();
    document.querySelectorAll('[data-found]').forEach(function (group) {
      var found = 0;
      group.querySelectorAll('.vr').forEach(function (row) {
        row.hidden = row.dataset.name.toLowerCase().indexOf(words) < 0;
        if (!row.hidden) found++;
      });
      var none = group.querySelector('[data-none]');
      if (none) {
        none.hidden = found > 0;
        if (!none.dataset.empty || none.dataset.empty === 'false') none.textContent = 'No track by that name in the vault.';
      }
      if (group.dataset.found === 'searching') group.hidden = !words || !found;
    });
    drawing.draw();
  }

  function playButton(id) {
    var here = ring();
    var fresh = shownId() !== id;
    if (fresh && queue.indexOf(id) < 0) queue = [];
    var from = here && here.id === id ? view.moment !== null ? view.moment : Number(here.canvas.dataset.from) || 0 : 0;
    if (fresh && from) play(id, from);
    else toggle(id);
  }

  function move(row, by) {
    var list = row.parentNode;
    var neighbour = by < 0 ? row.previousElementSibling : row.nextElementSibling;
    if (!neighbour || !neighbour.classList.contains('lane')) return;
    list.insertBefore(row, by < 0 ? neighbour : neighbour.nextSibling);
    sendOrder(list);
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
    ['play', 'pause', 'seeked', 'loadedmetadata', 'ended'].forEach(function (name) {
      audio.addEventListener(name, function () { follow(); showTimesButtons(); });
    });
    audio.addEventListener('error', function () {
      if (audio.getAttribute('src') && audio === live()) $('deck-file').textContent = "This file can't be played.";
    });
  });

  // Space plays and pauses, unless something that uses it has the focus.
  document.addEventListener('keydown', function (event) {
    var wave = event.target.id === 'ring' || event.target.id === 'deck-wave' ? event.target : null;
    if (wave && (event.key === 'ArrowLeft' || event.key === 'ArrowRight')) {
      event.preventDefault();
      var by = event.key === 'ArrowLeft' ? -5 : 5;
      var here = ring();
      if (wave.id === 'ring') {
        if (here) goTo(here, Math.min(here.seconds, Math.max(0, where(here) + by)));
      } else if (info[shownId()]) {
        seek(Math.min(info[shownId()].seconds, Math.max(0, live().currentTime + by)));
      }
    } else if (event.key === ' ' && playing && !event.target.closest('input, textarea, select, button, summary, a')) {
      event.preventDefault();
      toggle();
    } else if (event.key === 'Escape' && ring() && !document.querySelector('dialog[open]')) {
      if (view.marks) setMarks(null);
      pinNote(ring(), null);
      pickNote(null);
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
  document.addEventListener('htmx:sendError', function () {
    window.alert("Seal isn't running. Start it again from the Start menu.");
  });
  document.addEventListener('seal:theme', draw);
  window.addEventListener('resize', draw);

  arrive();
})();
