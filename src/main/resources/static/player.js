// The player on a track's page: a spectrogram, the spectrum on its side, the waveform and the stereo image of one export. sound.js works
// them out from the file itself; the picture is made in tiles by two workers.
(function () {
  'use strict';

  const $ = id => document.getElementById(id);
  const drawing = window.Contour;
  const { PIECE, ROWS, clamp, open, unpacked, copy, mono, moment, hertzAt, shareOf, levelOf } = window.SealSound;
  const url = id => '/versions/' + id + '/audio';

  /** An MP3 can't be read from the middle, so the browser unpacks all of it. */
  async function unpack(id) {
    const all = await (await fetch(url(id))).arrayBuffer();
    const sound = await new OfflineAudioContext(2, 1, 44100).decodeAudioData(all);
    const left = sound.getChannelData(0);
    return unpacked(sound.sampleRate, left, sound.numberOfChannels > 1 ? sound.getChannelData(1) : left);
  }

  // ---- The picture, in tiles of 256 columns. A zoom has its own tiles; until they are there, those of the last zoom and
  // of the whole track show through.

  const TILE = 256, KEEP = 60;
  let sound = null, voice = null, average = null;
  let tiles = new Map(), coming = new Set(), workers = [];
  let whole = 0, step = 0, before = 0;       // frames in a column: of the whole track, of this zoom, of the one before
  const view = { from: 0, to: 1 };
  const length = () => sound.frames / sound.rate;
  const zoomed = () => view.to - view.from < length() - 0.01;

  function hire() {
    const from = sound;
    // An unpacked MP3 is large and each worker needs its own copy, so that gets one.
    workers = Array.from({ length: sound.left ? 1 : 2 }, () => new Worker('/sound-worker.js'));
    workers.forEach(worker => {
      worker.busy = true;
      worker.onmessage = ({ data }) => {
        if (from !== sound) return;
        worker.busy = false;
        if (data.failed) return fail();
        if (data.key) keep(data);
        give();
      };
      worker.onerror = fail;
      worker.postMessage({ open: url(sound.id), rate: sound.rate, left: sound.left, right: sound.right });
    });
  }
  function dismiss() {
    workers.forEach(worker => worker.terminate());
    workers = [];
    tiles = new Map();
    coming = new Set();
    sound = voice = average = null;
    whole = step = before = 0;
  }

  const keyOf = (size, i) => size + ':' + i;
  const tilesOf = size => Math.ceil(sound.frames / size / TILE - 1e-6);

  /** What is missing, most wanted first: what you see, what comes next, then the rest of the whole track. */
  function missing() {
    const wanted = [], size = step * TILE, last = tilesOf(step) - 1;
    const first = Math.floor(view.from * sound.rate / size), end = Math.min(last, Math.floor((view.to * sound.rate - 1) / size));
    for (let i = first; i <= end; i++) wanted.push([step, i]);
    if (drawing.state.playing && zoomed()) for (let i = end + 1; i <= Math.min(last, end + 2); i++) wanted.push([step, i]);
    for (let i = 0; i < tilesOf(whole); i++) wanted.push([whole, i]);
    return wanted.filter(([size, i]) => !tiles.has(keyOf(size, i)) && !coming.has(keyOf(size, i)));
  }

  function give() {
    if (!sound || !step) return;
    const list = missing();
    workers.forEach(worker => {
      if (worker.busy || !list.length) return;
      const [size, i] = list.shift(), key = keyOf(size, i), first = i * TILE * size;
      const count = Math.min(TILE, Math.ceil((sound.frames - first) / size - 1e-6));
      coming.add(key);
      worker.busy = true;
      worker.postMessage({ key, first, step: size, count });
    });
    const all = tilesOf(whole), here = Array.from({ length: all }, (_, i) => tiles.has(keyOf(whole, i))).filter(Boolean).length;
    if ($('lab-busy')) $('lab-busy').style.width = (coming.size && here < all ? here / all * 100 : 0) + '%';
  }

  function keep({ key, shades, sum, high, low }) {
    const [size, i] = key.split(':').map(Number), tile = { size, first: i * TILE * size, count: high.length, shades, sum, high, low };
    coming.delete(key);
    tile.picture = document.createElement('canvas');
    tile.picture.width = tile.count;
    tile.picture.height = ROWS;
    paint(tile);
    tiles.set(key, tile);
    for (const [old, { size: of }] of tiles) {
      if (tiles.size <= KEEP + tilesOf(whole)) break;
      if (of !== whole && old !== key) tiles.delete(old);
    }
    if (size === whole && !average) averageOut();
    draw();
  }

  /** The loudness of every row over the whole track, once all of it is there. */
  function averageOut() {
    const all = Array.from({ length: tilesOf(whole) }, (_, i) => tiles.get(keyOf(whole, i)));
    if (!all.every(Boolean)) return;
    const columns = all.reduce((sum, tile) => sum + tile.count, 0);
    average = Float32Array.from({ length: ROWS }, (_, row) => 10 * Math.log10(all.reduce((sum, tile) => sum + tile.sum[row], 0) / columns + 1e-12));
  }

  /** Takes up the zoom the view has now, or the width of the window. */
  function settle() {
    const width = $('lab-sound').clientWidth;
    if (!width) return;
    const now = (view.to - view.from) * sound.rate / width;
    if (!whole || !zoomed()) whole = now;
    if (Math.abs(now / step - 1) > 1e-6 || !step) { before = step; step = now; }
    give();
    draw();
  }

  // ---- Colours: one scale for the picture and the bars, from the ground to the ink or as a heatmap

  // It starts at the page's own ground and then goes one way all along, lighter on dark and darker on light, so louder
  // always looks louder.
  const HEAT = {
    dark: [[0.2, '#1c1a6e'], [0.4, '#7b1fa2'], [0.58, '#d9304c'], [0.75, '#f98e1d'], [0.9, '#fbdf4b'], [1, '#fffce6']],
    light: [[0.2, '#f6dc8c'], [0.4, '#f7a62f'], [0.58, '#e04a32'], [0.75, '#a8185c'], [0.9, '#54127a'], [1, '#1a0a38']]
  };
  const HEAT_KEY = 'seal-heatmap';
  let heat = false;
  try { heat = localStorage.getItem(HEAT_KEY) === 'on'; } catch { /* not kept, then */ }

  let colour = {}, over = {}, scale = [];      // over: for what is drawn on top of the picture
  function readColours() {
    colour = drawing.colours();
    const dark = parseInt(colour.sunk.slice(1, 3), 16) < 128;
    // Red is one of its colours, so what is drawn on it is in ink.
    over = heat ? { ...colour, red: colour.ink } : colour;
    const pairs = heat ? [[0, colour.sunk], ...HEAT[dark ? 'dark' : 'light']] : [[0, colour.sunk], [0.3, colour.line], [0.55, colour.strong], [0.78, colour.mid], [1, colour.ink]];
    const at = pairs.map(([stop]) => stop), stops = pairs.map(([, hex]) => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16)));
    scale = Array.from({ length: 256 }, (_, i) => {
      const k = Math.max(0, at.findIndex(stop => i / 255 <= stop) - 1), t = (i / 255 - at[k]) / (at[k + 1] - at[k]);
      return stops[k].map((value, c) => value + (stops[k + 1][c] - value) * t);
    });
  }

  function paint({ picture, shades, count }) {
    const pen = picture.getContext('2d'), image = pen.createImageData(count, ROWS);
    for (let c = 0; c < count; c++) {
      for (let row = 0; row < ROWS; row++) {
        const [r, g, b] = scale[shades[c * ROWS + row]], at = ((ROWS - 1 - row) * count + c) * 4;
        image.data[at] = r; image.data[at + 1] = g; image.data[at + 2] = b; image.data[at + 3] = 255;
      }
    }
    pen.putImageData(image, 0, 0);
  }

  // ---- Drawing

  let hover = null;      // where the pointer is: a share of the width, hertz or both
  let following = true;  // whether the view stays with what plays; only when zoomed in
  let near = null;       // the to-do under it
  let ask = null;        // where a new to-do will go
  let asked = false;
  function draw() {
    if (asked || !$('lab')) return;
    asked = true;
    requestAnimationFrame(() => { asked = false; if ($('lab') && sound) render(); });
  }

  let pen, W, H;
  function prepare(id) {
    const canvas = $(id), dense = Math.min(2, window.devicePixelRatio || 1);
    W = canvas.clientWidth;
    H = canvas.clientHeight;
    const width = Math.round(W * dense), height = Math.round(H * dense);
    if (canvas.width !== width || canvas.height !== height) { canvas.width = width; canvas.height = height; }
    pen = canvas.getContext('2d');
    pen.setTransform(dense, 0, 0, dense, 0, 0);
    pen.clearRect(0, 0, W, H);
    pen.font = '11px "DM Mono", monospace';
    pen.textBaseline = 'middle';
    pen.textAlign = 'center';
  }
  function line(x, y, x2, y2, stroke, width = 1, alpha = 1) {
    pen.globalAlpha = alpha;
    pen.strokeStyle = stroke;
    pen.lineWidth = width;
    pen.beginPath();
    pen.moveTo(x, y);
    pen.lineTo(x2, y2);
    pen.stroke();
    pen.globalAlpha = 1;
  }

  const playingHere = () => drawing.state.playing && drawing.state.version === $('lab').dataset.version;
  const X = seconds => (seconds - view.from) / (view.to - view.from) * W;
  const Y = hertz => H - shareOf(hertz) * H;
  const SCALE = [[30, '30'], [60, '60'], [100, '100'], [200, '200'], [400, '400'], [1000, '1k'], [2000, '2k'], [4000, '4k'], [8000, '8k'], [16000, '16k']];
  const short = hertz => hertz < 1000 ? String(Math.round(hertz)) : (hertz / 1000).toFixed(hertz < 10000 ? 1 : 0) + 'k';
  const pins = () => [...document.querySelectorAll('#page [data-pin]')].map(el => ({
    id: el.dataset.note, seconds: Number(el.dataset.at), hertz: el.dataset.hertz ? Number(el.dataset.hertz) : null,
    done: el.classList.contains('done'), says: el.querySelector('.say-what').textContent
  }));
  const pinY = pin => pin.hertz ? Y(pin.hertz) : 12;

  function render() {
    const now = window.Seal.where(), all = pins(), lit = all.find(pin => pin.id === (near || listed || drawing.state.note));
    if (following && playingHere() && !ask && zoomed()) follow(now);
    if (hover) hover.seconds = hover.share === null ? null : view.from + hover.share * (view.to - view.from);
    const look = playingHere() || !hover || hover.seconds === null ? now : hover.seconds;
    const hertz = hover && hover.hertz || ask && ask.hertz || lit && lit.hertz || null;
    renderParts();
    renderSound(now, hertz, all, lit);
    renderPicked(all.find(pin => pin.id === drawing.state.note));
    renderScale(hertz);
    renderLevels(look, hertz);
    renderWave(now);
    renderTimes();
    renderStereo(look);
    $('lab-out').disabled = $('lab-all').disabled = !zoomed();
    $('lab-follow').setAttribute('aria-pressed', String(following && zoomed()));
    $('lab-heat').setAttribute('aria-pressed', String(heat));
  }

  /** Keeps what plays in the middle, by whole pixels, so that the picture stays sharp while it moves. */
  function follow(now) {
    const span = view.to - view.from, pixel = span / $('lab-sound').clientWidth / Math.min(2, window.devicePixelRatio || 1);
    const from = clamp(Math.round((now - span / 2) / pixel) * pixel, 0, length() - span);
    if (from === view.from) return;
    view.from = from;
    view.to = from + span;
    give();
  }

  /** The names of the sections over what they cover; while their times are being set, those that have one already. */
  function renderParts() {
    const { marks } = drawing.state, all = drawing.sections();
    const named = all.map((part, i) => ({ ...part, start: marks ? marks[i] ?? null : part.start })).filter(part => part.start !== null);
    $('lab-parts').hidden = $('lab-gap').hidden = !named.length;
    if (!named.length) return;
    prepare('lab-parts');
    pen.textAlign = 'left';
    named.forEach((part, i) => {
      const from = X(part.start), to = i + 1 < named.length ? X(named[i + 1].start) : X(length());
      if (to < 0 || from > W) return;
      if (i) line(from, 0, from, H, colour.strong);
      const at = Math.max(0, from) + 8;
      if (pen.measureText(part.name).width > Math.min(W, to) - at - 4) return;
      pen.fillStyle = part.done || marks ? colour.ink : colour.dim;
      pen.fillText(part.name, at, H / 2);
    });
  }
  const renderMarks = () => (drawing.state.marks || []).slice(1).forEach(at => line(X(at), 0, X(at), H, over.ink, 1.4));

  function renderSound(now, hertz, all, lit) {
    prepare('lab-sound');
    const dense = Math.min(2, window.devicePixelRatio || 1), edge = frame => Math.round(X(frame / sound.rate) * dense) / dense;
    for (const size of new Set([whole, before, step])) {
      if (!size) continue;
      for (let i = Math.floor(view.from * sound.rate / size / TILE); i * TILE * size < view.to * sound.rate; i++) {
        const tile = tiles.get(keyOf(size, i));
        if (!tile) continue;
        const from = edge(tile.first), to = edge(tile.first + tile.count * size);
        pen.drawImage(tile.picture, from, 0, to - from, H);
      }
    }
    SCALE.forEach(([value]) => line(0, Y(value), W, Y(value), over.mid, 1, 0.16));
    if (heat) line(X(now), 0, X(now), H, over.sunk, 4, 0.7);
    line(X(now), 0, X(now), H, over.red, 1.5);
    if (hover && hover.seconds !== null) line(X(hover.seconds), 0, X(hover.seconds), H, over.ink, 1, 0.55);
    if (hertz) line(0, Y(hertz), W, Y(hertz), over.ink, 1, 0.9);
    renderMarks();
    all.forEach(pin => {
      if (pin.seconds < view.from || pin.seconds > view.to) return;
      const x = X(pin.seconds), y = pinY(pin);
      pen.globalAlpha = pin.done ? 0.55 : 1;
      pen.fillStyle = pin.done ? over.ink : over.sunk;
      pen.fillRect(x - 5, y - 5, 10, 10);
      pen.strokeStyle = pin === lit ? over.red : over.ink;
      pen.lineWidth = pin === lit ? 2.5 : 1.6;
      pen.strokeRect(x - 5, y - 5, 10, 10);
      pen.globalAlpha = 1;
    });
    if (!ask) return;
    pen.strokeStyle = over.red;
    pen.lineWidth = 2;
    pen.strokeRect(X(ask.seconds) - 6, Y(ask.hertz) - 6, 12, 12);
  }

  // ---- The to-do that was chosen: the sight flies to it, and its card stays beside it while the picture moves

  let picks = 0;         // so that choosing the same one again flies again
  document.addEventListener('seal:note', () => { picks++; draw(); });

  function renderPicked(pin) {
    const card = $('lab-info'), shown = pin && !ask && pin.seconds >= view.from && pin.seconds <= view.to;
    card.hidden = !shown;
    if (!shown) return;
    const x = X(pin.seconds), y = pinY(pin);
    if (drawing.sightOn(pen, W, H, pin.id + ' ' + picks, x, y, over.red)) draw();
    const says = [drawing.clock(pin.seconds), pin.hertz && called(pin.hertz)].filter(Boolean).join(', ');
    if ($('lab-what').textContent !== pin.says) $('lab-what').textContent = pin.says;
    if ($('lab-at').textContent !== says) $('lab-at').textContent = says;
    const done = pin.done ? 'Not done' : 'Done';
    if ($('lab-done').textContent !== done) $('lab-done').textContent = done;
    $('lab-done').hidden = !tickOf(pin.id);
    const wide = card.offsetWidth, tall = card.offsetHeight, AWAY = 26;
    const beside = x + AWAY + wide <= W - 8 ? x + AWAY : x - AWAY - wide, fits = beside >= 8;
    card.style.left = (fits ? beside : clamp(x - wide / 2, 8, Math.max(8, W - wide - 8))) + 'px';
    card.style.top = $('lab-sound').offsetTop + (fits ? clamp(y - 14, 8, Math.max(8, H - tall - 8)) : y + AWAY + tall <= H - 8 ? y + AWAY : Math.max(8, y - AWAY - tall)) + 'px';
  }
  const tickOf = id => document.querySelector(`#page [data-note="${id}"] .tick`);

  function renderScale(hertz) {
    prepare('lab-scale');
    pen.fillStyle = colour.dim;
    SCALE.forEach(([value, name]) => { if (!hertz || Math.abs(Y(value) - Y(hertz)) >= 15) pen.fillText(name, W / 2, Y(value)); });
    if (!hertz) return;
    const y = clamp(Y(hertz), 9, H - 9);
    pen.fillStyle = colour.ink;
    pen.fillRect(0, y - 9, W, 18);
    pen.fillStyle = colour.sunk;
    pen.fillText(short(hertz), W / 2, y);
  }

  let heard = { plain: new Float32Array(ROWS), levels: new Float32Array(ROWS).fill(-120) };
  function renderLevels(seconds, hertz) {
    prepare('lab-levels');
    const frame = Math.round(seconds * sound.rate), found = moment(sound, voice, frame);
    if (found) heard = found;
    bring(frame, !found);
    const { levels, plain } = heard;
    const bars = Math.max(20, Math.floor(H / 7)), picked = hertz ? Math.floor(shareOf(hertz) * bars) : -1;
    for (let bar = 0; bar < bars; bar++) {
      let most = 0;
      for (let row = Math.floor(bar / bars * ROWS); row < (bar + 1) / bars * ROWS; row++) most = Math.max(most, levelOf(levels[row], row));
      pen.fillStyle = bar === picked ? over.red : `rgb(${scale[Math.round((heat ? Math.max(0.2, most) : 0.35 + 0.65 * most) * 255)]})`;
      pen.fillRect(0, H - (bar + 1) / bars * H + 0.5, most * (W - 6), H / bars - 1);
    }
    if (average) {
      pen.strokeStyle = over.ink;
      pen.lineWidth = 1.2;
      pen.beginPath();
      for (let row = 0; row < ROWS; row += 3) pen.lineTo(levelOf(average[row], row) * (W - 6), H - row / ROWS * H);
      pen.stroke();
    }
    if (hertz) line(0, Y(hertz), W, Y(hertz), over.ink, 1, 0.9);
    const level = hertz ? 10 * Math.log10(plain[clamp(Math.floor(shareOf(hertz) * ROWS), 0, ROWS - 1)] + 1e-12) : null;
    $('lab-level').textContent = level === null ? '' : level < -100 ? 'silent' : Math.round(level) + ' dB';
  }

  /** The pieces round a moment, since it may be playing. They are drawn when it had to wait for them. */
  function bring(frame, waiting) {
    const piece = Math.floor(clamp(frame, 0, sound.frames - 1) / PIECE), last = Math.floor((sound.frames - 1) / PIECE), from = sound;
    const wanted = [piece - 1, piece, piece + 1].filter(i => i >= 0 && i <= last && !sound.get(i));
    if (wanted.length) Promise.all(wanted.map(i => from.want(i))).then(() => { if (waiting && from === sound) draw(); }).catch(() => {});
  }

  /** The heatmap for the waveform: the further from the middle, the louder. It starts where it can be told from the ground. */
  function heights(middle, tall) {
    const fill = pen.createLinearGradient(0, middle - tall, 0, middle + tall), STEPS = 12;
    for (let i = 0; i <= STEPS; i++) {
      const loud = Math.abs(i / STEPS * 2 - 1);
      fill.addColorStop(i / STEPS, `rgb(${scale[Math.round((0.3 + 0.65 * loud) * 255)].map(Math.round)})`);
    }
    return fill;
  }

  function renderWave(now) {
    prepare('lab-wave');
    const middle = H / 2, tall = middle * 0.94;
    pen.fillStyle = heat ? heights(middle, tall) : colour.ink;
    for (let x = 0; x < W; x++) {
      const seconds = view.from + (x + 0.5) / W * (view.to - view.from), frame = seconds * sound.rate;
      let tile = null;
      for (const size of [step, before, whole]) if (size && !tile) tile = tiles.get(keyOf(size, Math.floor(frame / size / TILE)));
      if (!tile) continue;
      const c = clamp(Math.floor((frame - tile.first) / tile.size), 0, tile.count - 1);
      pen.globalAlpha = seconds < now ? 1 : 0.55;
      const top = Math.min(1, tile.high[c]), bottom = Math.max(-1, tile.low[c]);
      pen.fillRect(x, middle - top * tall, 1, Math.max(1, (top - bottom) * tall));
    }
    pen.globalAlpha = 1;
    line(X(now), 0, X(now), H, over.red, 1.5);
    renderMarks();
    if (hover && hover.seconds !== null) line(X(hover.seconds), 0, X(hover.seconds), H, over.ink, 1, 0.55);
  }

  function renderTimes() {
    prepare('lab-time');
    const span = view.to - view.from, step = [0.5, 1, 2, 5, 10, 15, 30, 60, 120, 300, 600].find(s => span / s < W / 60) || 1200;
    const at = hover && hover.seconds !== null ? clamp(X(hover.seconds), 26, W - 26) : null;
    pen.fillStyle = colour.dim;
    for (let seconds = Math.ceil(view.from / step) * step; seconds < view.to; seconds += step) {
      const x = X(seconds);
      if (x < 18 || x > W - 18 || at !== null && Math.abs(x - at) < 46) continue;
      pen.fillText(drawing.clock(seconds + 0.001) + (step < 1 ? '.' + Math.round(seconds % 1 * 10) : ''), x, H / 2);
    }
    if (at === null) return;
    pen.fillStyle = colour.ink;
    pen.fillText(drawing.clock(hover.seconds) + '.' + Math.floor(hover.seconds % 1 * 10), at, H / 2);
  }

  const LOOK = 4096, left = new Float32Array(LOOK), right = new Float32Array(LOOK);
  function renderStereo(seconds) {
    prepare('lab-stereo');
    const x = W / 2, y = (H - 22) / 2, r = Math.min(x, y) - 8;
    pen.strokeStyle = colour.strong;
    pen.lineWidth = 1;
    pen.beginPath();
    pen.moveTo(x, y - r); pen.lineTo(x + r, y); pen.lineTo(x, y + r); pen.lineTo(x - r, y); pen.closePath();
    pen.moveTo(x - r / 2, y - r / 2); pen.lineTo(x + r / 2, y + r / 2);
    pen.moveTo(x + r / 2, y - r / 2); pen.lineTo(x - r / 2, y + r / 2);
    pen.stroke();
    pen.fillStyle = colour.dim;
    pen.fillText('L', x - r / 2 - 12, y - r / 2 - 4);
    pen.fillText('R', x + r / 2 + 12, y - r / 2 - 4);
    const here = copy(sound, Math.round(seconds * sound.rate) - LOOK / 2, LOOK, left, right);
    let ll = 0, rr = 0, lr = 0;
    if (here) {
      pen.strokeStyle = colour.ink;
      pen.globalAlpha = 0.75;
      pen.beginPath();
      for (let i = 0; i < LOOK; i++) {
        const a = clamp(left[i], -1, 1), b = clamp(right[i], -1, 1);
        ll += a * a; rr += b * b; lr += a * b;
        // The middle of the window is drawn; the whole of it counts for the meter.
        if (i >= LOOK / 4 && i < LOOK * 3 / 4) pen.lineTo(x + (b - a) * r / 2, y - (a + b) * r / 2);
      }
      pen.stroke();
      pen.globalAlpha = 1;
    }
    const sounding = ll > 1e-6 && rr > 1e-6, match = sounding ? lr / Math.sqrt(ll * rr) : 0, against = match <= -0.05, bar = H - 12;
    line(10, bar, W - 10, bar, colour.strong);
    line(x, bar - 4, x, bar + 4, colour.strong);
    if (sounding) {
      pen.fillStyle = against ? colour.red : colour.ink;
      pen.fillRect(10 + (match + 1) / 2 * (W - 20) - 3, bar - 5, 6, 10);
    }
    $('lab-mono').textContent = sounding ? 'mono ' + (against ? '−' : '') + Math.abs(match).toFixed(1) : '';
  }

  // ---- Where the view is

  let later = 0;
  function look(from, span) {
    const wide = clamp(span, Math.min(2, length()), length());
    view.from = clamp(from, 0, length() - wide);
    view.to = view.from + wide;
    draw();
    clearTimeout(later);
    later = setTimeout(() => { if ($('lab') && sound) settle(); }, 120);
  }
  function zoom(by, at) {
    const span = clamp((view.to - view.from) * by, Math.min(2, length()), length());
    look(at - (at - view.from) / (view.to - view.from) * span, span);
  }
  /** Brings a moment into view without changing how close it is. */
  function reveal(seconds) {
    const span = view.to - view.from;
    if (sound && (seconds < view.from || seconds > view.to)) look(seconds - span / 2, span);
  }

  /** With the whole track in view there is nothing to follow, so then it zooms in first. */
  function setFollowing(centre) {
    following = !(following && zoomed());
    if (following && !zoomed()) look(centre - NEAR / 2, NEAR);
    else draw();
  }
  const NEAR = 15;       // seconds

  // ---- The pointer

  function spot(canvas, event) {
    const box = canvas.getBoundingClientRect(), x = event.clientX - box.left, y = event.clientY - box.top;
    return { x, y, width: box.width, height: box.height, seconds: clamp(view.from + x / box.width * (view.to - view.from), 0, length()), hertz: hertzAt(clamp(1 - y / box.height, 0, 1)) };
  }
  const NOTES = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'];
  function called(hertz) {
    const key = Math.round(69 + 12 * Math.log2(hertz / 440));
    return (hertz < 1000 ? Math.round(hertz) + ' Hz' : (hertz / 1000).toFixed(hertz < 10000 ? 1 : 0) + ' kHz') + ', ' + NOTES[key % 12] + (Math.floor(key / 12) - 1);
  }
  function pinAt(at) {
    W = at.width;
    H = at.height;
    const found = pins().map(pin => ({ pin, far: Math.hypot(X(pin.seconds) - at.x, pinY(pin) - at.y) })).filter(p => p.far < 12).sort((a, b) => a.far - b.far)[0];
    return found ? found.pin : null;
  }

  window.Tips.sound = (canvas, event) => {
    if (!sound || ask) return '';
    const at = spot(canvas, event), pin = pinAt(at);
    if (drawing.state.marks) return drawing.clock(at.seconds);
    if (pin && pin.id === drawing.state.note) return '';
    return pin ? pin.says : called(at.hertz);
  };
  window.Tips.levels = (canvas, event) => sound ? called(spot(canvas, event).hertz) : '';

  let listed = null;     // the to-do under the pointer in the list
  document.addEventListener('pointermove', event => {
    if (!sound || !$('lab')) return;
    const { id } = event.target, item = event.target.closest('#page [data-note]');
    listed = item ? item.dataset.note : null;
    near = null;
    if (id === 'lab-sound') {
      const at = spot(event.target, event), pin = pinAt(at);
      near = pin && pin.id;
      hover = { share: clamp(at.x / at.width, 0, 1), hertz: at.hertz };
    } else if (id === 'lab-levels') hover = { share: null, hertz: spot(event.target, event).hertz };
    else if (id === 'lab-wave') {
      const at = spot(event.target, event);
      hover = { share: clamp(at.x / at.width, 0, 1), hertz: null };
    }
    else hover = null;
    draw();
  });
  document.documentElement.addEventListener('pointerleave', () => { hover = near = listed = null; draw(); });

  document.addEventListener('wheel', event => {
    if (event.target.id !== 'lab-sound' || !sound || event.ctrlKey) return;
    event.preventDefault();
    const along = event.shiftKey ? event.deltaY || event.deltaX : Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : 0;
    const span = view.to - view.from;
    if (along) following = false;
    if (along) look(view.from + Math.sign(along) * span * 0.1, span);
    else if (event.deltaY) zoom(event.deltaY > 0 ? 1.25 : 0.8, spot(event.target, event).seconds);
  }, { passive: false });

  // ---- Asking for a to-do

  function openAsk(event, at) {
    const form = $('lab-ask'), box = $('lab').getBoundingClientRect();
    window.Seal.leaveNote();
    ask = { seconds: at.seconds, hertz: at.hertz };
    form.hidden = false;
    form.reset();
    form.elements.seconds.value = at.seconds.toFixed(2);
    form.elements.hertz.value = at.hertz.toFixed(1);
    form.elements.hertz.disabled = false;
    $('lab-spot').textContent = drawing.clock(at.seconds) + ', ' + called(at.hertz).split(',')[0];
    form.style.left = clamp(event.clientX - box.left + 12, 8, Math.max(8, box.width - form.offsetWidth - 8)) + 'px';
    form.style.top = clamp(event.clientY - box.top + 12, 8, Math.max(8, box.height - form.offsetHeight - 8)) + 'px';
    form.elements.body.focus({ preventScroll: true });
    draw();
  }
  function shutAsk() {
    ask = null;
    if ($('lab-ask')) $('lab-ask').hidden = true;
    draw();
  }

  document.addEventListener('click', event => {
    if (!$('lab')) return;
    const moment = event.target.closest('[data-moment]');
    if (moment) return reveal(Number(moment.closest('[data-note]').dataset.at));
    const words = event.target.closest('#page [data-pin] .say-what');
    if (words && sound) {
      const { note, at } = words.closest('[data-note]').dataset;
      reveal(Number(at));
      return window.Seal.goToNote(note);
    }
    const button = event.target.closest('canvas, button');
    if (!button || !sound) return;
    const now = window.Seal.where(), centre = now >= view.from && now <= view.to ? now : (view.from + view.to) / 2;
    if (drawing.state.marks && (button.id === 'lab-sound' || button.id === 'lab-wave')) window.Seal.mark(spot(button, event).seconds);
    else if (button.id === 'lab-sound') {
      const at = spot(button, event), pin = pinAt(at);
      if (pin) { shutAsk(); window.Seal.goToNote(pin.id); }
      else if ($('lab-ask')) openAsk(event, at);
      else window.Seal.goTo(at.seconds);
    } else if (button.id === 'lab-wave') window.Seal.goTo(spot(button, event).seconds);
    else if (button.id === 'lab-in') zoom(0.5, centre);
    else if (button.id === 'lab-out') zoom(2, centre);
    else if (button.id === 'lab-all') look(0, length());
    else if (button.id === 'lab-follow') setFollowing(now);
    else if (button.id === 'lab-heat') setHeat();
    else if (button.id === 'lab-no') shutAsk();
    else if (button.id === 'lab-leave') window.Seal.leaveNote();
    else if (button.id === 'lab-done') tickOf(drawing.state.note).click();
    else if (button.id === 'lab-here') {
      const { seconds } = ask;
      shutAsk();
      window.Seal.play($('lab').dataset.version, seconds);
    }
  });
  document.addEventListener('change', event => {
    if (event.target.id === 'lab-only') $('lab-ask').elements.hertz.disabled = event.target.checked;
  });
  document.addEventListener('keydown', event => {
    if (event.key !== 'Escape' || !ask) return;
    event.stopPropagation();
    shutAsk();
  }, true);

  // ---- Coming and going. A saved to-do brings a new page with the same recording, which keeps its place and its picture.

  let place = 0;
  let visit = 0;
  function fail() {
    if ($('lab-busy')) $('lab-busy').style.width = 0;
    if ($('lab-problem')) $('lab-problem').hidden = false;
  }

  async function arrive() {
    hover = near = ask = listed = null;
    const lab = $('lab'), id = lab && lab.dataset.version;
    if (lab && sound && sound.id === id) {
      if (!$('lab-wave').dataset.from) $('lab-wave').dataset.from = place;
      return settle();
    }
    const mine = ++visit;
    dismiss();
    if (!lab) return;
    try {
      const opened = await open(url(id), 24) || await unpack(id);
      if (mine !== visit) return;
      if (!opened.frames) return fail();
      sound = Object.assign(opened, { id });
      voice = mono(sound);
      view.from = 0;
      view.to = length();
      hire();
      settle();
    } catch (error) {
      if (mine === visit) fail();
    }
  }

  function setHeat() {
    heat = !heat;
    try { localStorage.setItem(HEAT_KEY, heat ? 'on' : 'off'); } catch { /* not kept, then */ }
    repaint();
  }

  function repaint() {
    if (!$('lab')) return;
    readColours();
    tiles.forEach(paint);
    draw();
  }

  document.addEventListener('htmx:beforeSwap', () => { if ($('lab')) place = window.Seal.where(); });
  document.addEventListener('htmx:afterSettle', () => { readColours(); arrive(); });
  document.addEventListener('seal:moved', draw);
  document.addEventListener('seal:theme', repaint);
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', repaint);
  document.fonts.load('12px "DM Mono"').then(draw);
  window.addEventListener('resize', () => { if ($('lab') && sound) look(view.from, view.to - view.from); });

  readColours();
  arrive();
})();
