// The player page: a spectrogram, the spectrum on its side, the waveform and the stereo image of one export. Everything
// is worked out here from the file itself, a piece at a time, so the length of a recording doesn't matter.
(function () {
  'use strict';

  const $ = id => document.getElementById(id);
  const drawing = window.Contour;
  const clamp = (value, low, high) => Math.max(low, Math.min(high, value));

  // ---- Reading the recording

  const PIECE = 1 << 17;         // frames in a piece, about three seconds
  const KEEP = 64;               // pieces kept in memory, about 64 MB
  const HEAD = 1 << 20;          // where a WAV's sound has to start

  async function bytes(url, from, to) {
    const answer = await fetch(url, { cache: 'no-store', headers: { Range: `bytes=${from}-${to}` } });
    if (!answer.ok) throw new Error('No audio');
    const whole = (answer.headers.get('Content-Range') || '').split('/')[1];
    return { data: await answer.arrayBuffer(), whole: Number(whole) || Number(answer.headers.get('Content-Length')) };
  }

  /** Where the samples of a WAV are and how they are written, or null when it isn't one. */
  function wavFormat(data, whole) {
    const view = new DataView(data);
    const tag = at => String.fromCharCode(view.getUint8(at), view.getUint8(at + 1), view.getUint8(at + 2), view.getUint8(at + 3));
    if (data.byteLength < 44 || tag(0) !== 'RIFF' || tag(8) !== 'WAVE') return null;
    let format = null;
    for (let at = 12; at + 8 <= data.byteLength;) {
      const size = view.getUint32(at + 4, true), body = at + 8;
      if (tag(at) === 'fmt ') {
        let code = view.getUint16(body, true);
        if (code === 0xFFFE) code = view.getUint16(body + 24, true);
        format = { code, channels: view.getUint16(body + 2, true), rate: view.getUint32(body + 4, true), bits: view.getUint16(body + 14, true) };
      }
      if (tag(at) === 'data') {
        const frame = format.channels * format.bits / 8;
        return { ...format, at: body, frame, frames: Math.floor(Math.min(size, whole - body) / frame) };
      }
      at = body + size + size % 2;
    }
    return null;
  }

  function samples(data, { code, channels, bits }) {
    const count = Math.floor(data.byteLength / (channels * bits / 8));
    const left = new Float32Array(count), right = channels > 1 ? new Float32Array(count) : left;
    const sides = channels > 1 ? [left, right] : [left];
    sides.forEach((side, c) => {
      if (code === 3 && bits === 32) {
        const all = new Float32Array(data);
        for (let i = 0; i < count; i++) side[i] = all[i * channels + c] || 0;
      } else if (bits === 16) {
        const all = new Int16Array(data);
        for (let i = 0; i < count; i++) side[i] = all[i * channels + c] / 32768;
      } else if (bits === 32) {
        const all = new Int32Array(data);
        for (let i = 0; i < count; i++) side[i] = all[i * channels + c] / 2147483648;
      } else if (bits === 24) {
        const all = new Uint8Array(data);
        for (let i = 0; i < count; i++) {
          const at = (i * channels + c) * 3;
          side[i] = (all[at] << 8 | all[at + 1] << 16 | all[at + 2] << 24) / 2147483648;
        }
      } else throw new Error('Unknown WAV');
    });
    return { left, right };
  }

  /** A recording by its pieces: get() gives one that is here, want() brings it. */
  async function openSound(id) {
    const url = '/versions/' + id + '/audio';
    const head = await bytes(url, 0, HEAD - 1);
    const wav = wavFormat(head.data, head.whole);
    if (!wav) {
      // An MP3 can't be read from the middle, so the browser unpacks all of it.
      const all = await (await fetch(url)).arrayBuffer();
      const sound = await new OfflineAudioContext(2, 1, 44100).decodeAudioData(all);
      const left = sound.getChannelData(0), right = sound.numberOfChannels > 1 ? sound.getChannelData(1) : left;
      const get = i => ({ left: left.subarray(i * PIECE, (i + 1) * PIECE), right: right.subarray(i * PIECE, (i + 1) * PIECE) });
      return { id, rate: sound.sampleRate, frames: sound.length, get, want: async i => get(i) };
    }
    const here = new Map(), coming = new Map();
    const get = i => {
      const piece = here.get(i);
      if (piece) { here.delete(i); here.set(i, piece); }
      return piece;
    };
    const want = i => {
      const piece = get(i);
      if (piece) return Promise.resolve(piece);
      if (coming.has(i)) return coming.get(i);
      const from = wav.at + i * PIECE * wav.frame, to = Math.min(from + PIECE * wav.frame, wav.at + wav.frames * wav.frame) - 1;
      const asked = bytes(url, from, to).then(({ data }) => {
        here.set(i, samples(data, wav));
        while (here.size > KEEP) here.delete(here.keys().next().value);
        return here.get(i);
      }).finally(() => coming.delete(i));
      coming.set(i, asked);
      return asked;
    };
    return { id, rate: wav.rate, frames: wav.frames, get, want };
  }

  /** Copies frames out of the pieces that are here; false when one is missing. Before the start and after the end is silence. */
  function copy(from, count, left, right) {
    for (let i = 0; i < count;) {
      const frame = from + i;
      if (frame < 0 || frame >= sound.frames) { left[i] = right[i] = 0; i++; continue; }
      const piece = sound.get(Math.floor(frame / PIECE));
      if (!piece) return false;
      const at = frame % PIECE, some = Math.min(count - i, piece.left.length - at);
      if (some <= 0) return false;
      left.set(piece.left.subarray(at, at + some), i);
      right.set(piece.right.subarray(at, at + some), i);
      i += some;
    }
    return true;
  }

  // ---- Frequencies: a long window for the lows, where notes lie close, and a short one for the highs, where time matters

  const LOWEST = 20, HIGHEST = 20000, ROWS = 300;
  const hertzAt = share => LOWEST * (HIGHEST / LOWEST) ** share;
  const shareOf = hertz => Math.log(hertz / LOWEST) / Math.log(HIGHEST / LOWEST);
  const WINDOWS = [[8192, 260], [2048, 2200], [1024, Infinity]];   // frames, and up to which frequency

  const plans = {};
  function plan(n) {
    if (plans[n]) return plans[n];
    const shape = new Float32Array(n), cos = new Float32Array(n / 2), sin = new Float32Array(n / 2), turned = new Uint32Array(n);
    const bits = Math.log2(n);
    for (let i = 0; i < n; i++) {
      shape[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / n);
      for (let b = 0; b < bits; b++) if (i >> b & 1) turned[i] |= 1 << bits - 1 - b;
    }
    for (let i = 0; i < n / 2; i++) { cos[i] = Math.cos(2 * Math.PI * i / n); sin[i] = -Math.sin(2 * Math.PI * i / n); }
    return plans[n] = { shape, cos, sin, turned, re: new Float32Array(n), im: new Float32Array(n), left: new Float32Array(n), right: new Float32Array(n) };
  }

  /** Adds the power of each frequency round a frame to `power`; false when the sound isn't here yet. */
  function transform(n, middle, power) {
    const { shape, cos, sin, turned, re, im, left, right } = plan(n);
    if (!copy(Math.round(middle) - n / 2, n, left, right)) return false;
    for (let i = 0; i < n; i++) { re[turned[i]] = (left[i] + right[i]) / 2 * shape[i]; im[i] = 0; }
    for (let size = 2; size <= n; size *= 2) {
      const half = size / 2, step = n / size;
      for (let i = 0; i < n; i += size) {
        for (let k = 0; k < half; k++) {
          const a = i + k, b = a + half, c = cos[k * step], s = sin[k * step];
          const x = re[b] * c - im[b] * s, y = re[b] * s + im[b] * c;
          re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y;
        }
      }
    }
    for (let k = 0; k < n / 2; k++) power[k] += (re[k] * re[k] + im[k] * im[k]) * 16 / n / n;
    return true;
  }

  const powers = WINDOWS.map(([n]) => new Float32Array(n / 2 + 1));
  /** The loudness in dB of every row at a frame. Over a wide column the short windows look more than once. */
  function column(middle, width, out, at) {
    for (let w = 0; w < WINDOWS.length; w++) {
      const n = WINDOWS[w][0], looks = clamp(Math.floor(width / n), 1, 4);
      powers[w].fill(0);
      for (let i = 0; i < looks; i++) if (!transform(n, middle + ((i + 0.5) / looks - 0.5) * width, powers[w])) return false;
      if (looks > 1) for (let k = 0; k < n / 2; k++) powers[w][k] /= looks;
    }
    for (let row = 0; row < ROWS; row++) {
      const low = hertzAt(row / ROWS), high = hertzAt((row + 1) / ROWS), w = WINDOWS.findIndex(([, top]) => low < top);
      const n = WINDOWS[w][0], power = powers[w], a = low * n / sound.rate, b = high * n / sound.rate;
      let most = 0;
      if (b - a < 1) {
        const k = Math.floor(a);
        if (k < n / 2) most = power[k] * (1 - a + k) + power[k + 1] * (a - k);
      } else for (let k = Math.floor(a); k <= b && k < n / 2; k++) most = Math.max(most, power[k]);
      out[at + row] = 10 * Math.log10(most + 1e-12);
    }
    return true;
  }

  // ---- Going through what is in view, a column per pixel

  let sound = null, whole = null, close = null, average = null, job = 0;
  const view = { from: 0, to: 1 };
  const length = () => sound.frames / sound.rate;

  async function analyse() {
    const mine = ++job, { from, to } = view, all = to - from >= length() - 0.01;
    const columns = Math.min(1000, Math.round($('lab-sound').clientWidth));
    if (!columns || all && whole && whole.columns >= columns) return busy(0);
    const first = Math.floor(from * sound.rate), last = Math.min(sound.frames, Math.ceil(to * sound.rate)), wide = (last - first) / columns;
    const part = { from, to, columns, rows: new Float32Array(columns * ROWS), high: new Float32Array(columns), low: new Float32Array(columns) };
    part.picture = document.createElement('canvas');
    part.picture.width = columns;
    part.picture.height = ROWS;
    part.reached = 0;                    // how many columns of the waveform are there
    // It fills in as it goes, over the coarser one. A wider window gets its own picture only when this one is done.
    if (!all) close = part;
    else if (!whole) whole = part;
    let next = 0, painted = 0, since = performance.now();
    const rest = async () => {
      if (performance.now() - since < (drawing.state.playing ? 8 : 14)) return true;
      if (part === whole || part === close) { paint(part, painted, next); painted = next; }
      busy(next / columns);
      draw();
      await new Promise(go => requestAnimationFrame(go));
      since = performance.now();
      return mine === job;
    };
    const start = Math.floor(Math.max(0, first - 4096) / PIECE), end = Math.floor((Math.min(sound.frames, last + 4096) - 1) / PIECE);
    for (let p = start; p <= end; p++) {
      for (let ahead = 1; ahead <= 4; ahead++) if (p + ahead <= end) sound.want(p + ahead).catch(() => {});
      const { left, right } = await sound.want(p);
      if (mine !== job) return;
      for (let i = Math.max(0, first - p * PIECE), stop = Math.min(left.length, last - p * PIECE); i < stop; i++) {
        const c = Math.min(columns - 1, Math.floor((p * PIECE + i - first) / wide));
        const top = Math.max(left[i], right[i]), bottom = Math.min(left[i], right[i]);
        if (top > part.high[c]) part.high[c] = top;
        if (bottom < part.low[c]) part.low[c] = bottom;
      }
      part.reached = p === end ? columns : Math.floor(((p + 1) * PIECE - first) / wide);
      while (next < columns && (p === end || first + (next + 1) * wide + 4096 < (p + 1) * PIECE)) {
        const middle = first + (next + 0.5) * wide;
        if (!column(middle, wide, part.rows, next * ROWS)) {
          await Promise.all([-1, 0].map(by => p + by >= 0 && sound.want(p + by)));
          if (mine !== job || !column(middle, wide, part.rows, next * ROWS)) return;
        }
        next++;
        if (!await rest()) return;
      }
      if (!await rest()) return;
    }
    paint(part, 0, columns);
    if (all) { whole = part; average = averageOf(part); }
    busy(0);
    draw();
  }

  const busy = share => { if ($('lab-busy')) $('lab-busy').style.width = share * 100 + '%'; };

  function averageOf({ rows, columns }) {
    return Float32Array.from({ length: ROWS }, (_, row) => {
      let sum = 0;
      for (let c = 0; c < columns; c++) sum += 10 ** (rows[c * ROWS + row] / 10);
      return 10 * Math.log10(sum / columns);
    });
  }

  // ---- Colours: one scale from the ground to the ink, for the picture and the bars. Music falls off towards the highs, so
  // what is shown rises with the frequency; the dB that are written out don't.

  const QUIET = -70, LOUD = -12, RISE = 3.5;         // dB, dB, dB per octave
  const levelOf = (db, row) => clamp((db + RISE * (row / ROWS * Math.log2(HIGHEST / LOWEST) - 2) - QUIET) / (LOUD - QUIET), 0, 1);
  let colour = {}, scale = [];
  function readColours() {
    colour = drawing.colours();
    const stops = [colour.sunk, colour.line, colour.strong, colour.mid, colour.ink].map(hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16)));
    const at = [0, 0.3, 0.55, 0.78, 1];
    scale = Array.from({ length: 256 }, (_, i) => {
      const k = Math.max(0, at.findIndex(stop => i / 255 <= stop) - 1), t = (i / 255 - at[k]) / (at[k + 1] - at[k]);
      return stops[k].map((value, c) => value + (stops[k + 1][c] - value) * t);
    });
  }

  function paint(part, from, to) {
    if (to <= from) return;
    const pen = part.picture.getContext('2d'), image = pen.createImageData(to - from, ROWS);
    for (let c = from; c < to; c++) {
      for (let row = 0; row < ROWS; row++) {
        const [r, g, b] = scale[Math.round(levelOf(part.rows[c * ROWS + row], row) * 255)], at = ((ROWS - 1 - row) * (to - from) + c - from) * 4;
        image.data[at] = r; image.data[at + 1] = g; image.data[at + 2] = b; image.data[at + 3] = 255;
      }
    }
    pen.putImageData(image, from, 0);
  }

  // ---- Drawing

  let hover = null;      // where the pointer is: seconds, hertz or both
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
    if (playingHere() && !hover && !ask) follow(now);
    const look = playingHere() || !hover || hover.seconds === null ? now : hover.seconds;
    const hertz = hover && hover.hertz || ask && ask.hertz || lit && lit.hertz || null;
    renderSound(now, hertz, all, lit);
    renderScale(hertz);
    renderLevels(look, hertz);
    renderWave(now);
    renderTimes();
    renderStereo(look);
    $('lab-out').disabled = $('lab-all').disabled = view.to - view.from >= length() - 0.01;
  }

  /** While it plays zoomed in, the view turns the page at the end. */
  function follow(now) {
    const span = view.to - view.from;
    if (span >= length() - 0.01 || now >= view.from && now <= view.to) return;
    look(now, span);
  }

  function renderSound(now, hertz, all, lit) {
    prepare('lab-sound');
    for (const part of [whole, close]) {
      if (part && part.to > view.from && part.from < view.to) pen.drawImage(part.picture, X(part.from), 0, X(part.to) - X(part.from), H);
    }
    SCALE.forEach(([value]) => line(0, Y(value), W, Y(value), colour.mid, 1, 0.16));
    line(X(now), 0, X(now), H, colour.red, 1.5);
    if (hover && hover.seconds !== null) line(X(hover.seconds), 0, X(hover.seconds), H, colour.ink, 1, 0.55);
    if (hertz) line(0, Y(hertz), W, Y(hertz), colour.ink, 1, 0.9);
    all.forEach(pin => {
      if (pin.seconds < view.from || pin.seconds > view.to) return;
      const x = X(pin.seconds), y = pinY(pin);
      pen.globalAlpha = pin.done ? 0.55 : 1;
      pen.fillStyle = pin.done ? colour.ink : colour.sunk;
      pen.fillRect(x - 5, y - 5, 10, 10);
      pen.strokeStyle = pin === lit ? colour.red : colour.ink;
      pen.lineWidth = pin === lit ? 2.5 : 1.6;
      pen.strokeRect(x - 5, y - 5, 10, 10);
      pen.globalAlpha = 1;
    });
    if (!ask) return;
    pen.strokeStyle = colour.red;
    pen.lineWidth = 2;
    pen.strokeRect(X(ask.seconds) - 6, Y(ask.hertz) - 6, 12, 12);
  }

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

  const levels = new Float32Array(ROWS).fill(-120);
  function renderLevels(seconds, hertz) {
    prepare('lab-levels');
    const frame = seconds * sound.rate;
    if (!column(frame, 1, levels, 0)) bring(frame);
    const bars = Math.max(20, Math.floor(H / 7)), picked = hertz ? Math.floor(shareOf(hertz) * bars) : -1;
    for (let bar = 0; bar < bars; bar++) {
      let most = 0;
      for (let row = Math.floor(bar / bars * ROWS); row < (bar + 1) / bars * ROWS; row++) most = Math.max(most, levelOf(levels[row], row));
      pen.fillStyle = bar === picked ? colour.red : `rgb(${scale[Math.round((0.35 + 0.65 * most) * 255)]})`;
      pen.fillRect(0, H - (bar + 1) / bars * H + 0.5, most * (W - 6), H / bars - 1);
    }
    if (average) {
      pen.strokeStyle = colour.ink;
      pen.lineWidth = 1.2;
      pen.beginPath();
      for (let row = 0; row < ROWS; row += 2) pen.lineTo(levelOf(average[row], row) * (W - 6), H - row / ROWS * H);
      pen.stroke();
    }
    if (hertz) line(0, Y(hertz), W, Y(hertz), colour.ink, 1, 0.9);
    const level = hertz ? levels[clamp(Math.floor(shareOf(hertz) * ROWS), 0, ROWS - 1)] : null;
    $('lab-level').textContent = level === null ? '' : level < -100 ? 'silent' : Math.round(level) + ' dB';
  }

  /** What is needed for a moment that isn't here, and the piece after it, since it may be playing. */
  function bring(frame) {
    const piece = Math.floor(clamp(frame, 0, sound.frames - 1) / PIECE), last = Math.floor((sound.frames - 1) / PIECE), from = sound;
    const wanted = [piece - 1, piece, piece + 1].filter(i => i >= 0 && i <= last);
    Promise.all(wanted.map(i => from.want(i))).then(() => { if (from === sound) draw(); }).catch(() => {});
  }

  function renderWave(now) {
    prepare('lab-wave');
    const middle = H / 2, tall = middle * 0.94;
    pen.fillStyle = colour.ink;
    for (let x = 0; x < W; x++) {
      const seconds = view.from + (x + 0.5) / W * (view.to - view.from);
      const place = part => clamp(Math.floor((seconds - part.from) / (part.to - part.from) * part.columns), 0, part.columns - 1);
      const near = close && seconds >= close.from && seconds <= close.to && place(close) < close.reached;
      const part = near ? close : whole;
      if (!part) break;
      const c = place(part);
      pen.globalAlpha = seconds < now ? 1 : 0.55;
      const top = Math.min(1, part.high[c]), bottom = Math.max(-1, part.low[c]);
      pen.fillRect(x, middle - top * tall, 1, Math.max(1, (top - bottom) * tall));
    }
    pen.globalAlpha = 1;
    line(X(now), 0, X(now), H, colour.red, 1.5);
    if (hover && hover.seconds !== null) line(X(hover.seconds), 0, X(hover.seconds), H, colour.ink, 1, 0.55);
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
    const here = copy(Math.round(seconds * sound.rate) - LOOK / 2, LOOK, left, right);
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
    later = setTimeout(() => { if ($('lab') && sound) analyse().catch(fail); }, 120);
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
    return pin ? pin.says : called(at.hertz);
  };
  window.Tips.levels = (canvas, event) => sound ? called(spot(canvas, event).hertz) : '';

  let listed = null;     // the to-do under the pointer in the list
  document.addEventListener('pointermove', event => {
    if (!sound || !$('lab')) return;
    const { id } = event.target, item = event.target.closest('.labtodos [data-note]');
    listed = item ? item.dataset.note : null;
    near = null;
    if (id === 'lab-sound') {
      const at = spot(event.target, event), pin = pinAt(at);
      near = pin && pin.id;
      hover = { seconds: at.seconds, hertz: at.hertz };
    } else if (id === 'lab-levels') hover = { seconds: null, hertz: spot(event.target, event).hertz };
    else if (id === 'lab-wave') hover = { seconds: spot(event.target, event).seconds, hertz: null };
    else hover = null;
    draw();
  });
  document.documentElement.addEventListener('pointerleave', () => { hover = near = listed = null; draw(); });

  document.addEventListener('wheel', event => {
    if (event.target.id !== 'lab-sound' || !sound || event.ctrlKey) return;
    event.preventDefault();
    const along = event.shiftKey ? event.deltaY || event.deltaX : Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : 0;
    const span = view.to - view.from;
    if (along) look(view.from + Math.sign(along) * span * 0.1, span);
    else if (event.deltaY) zoom(event.deltaY > 0 ? 1.25 : 0.8, spot(event.target, event).seconds);
  }, { passive: false });

  // ---- Asking for a to-do

  function openAsk(event, at) {
    const form = $('lab-ask'), box = $('lab').getBoundingClientRect();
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
    const button = event.target.closest('canvas, button');
    if (!button || !sound) return;
    const centre = clamp(window.Seal.where(), view.from, view.to);
    if (button.id === 'lab-sound') {
      const at = spot(button, event), pin = pinAt(at);
      if (pin) { shutAsk(); window.Seal.goToNote(pin.id); }
      else if ($('lab-ask')) openAsk(event, at);
      else window.Seal.goTo(at.seconds);
    } else if (button.id === 'lab-wave') window.Seal.goTo(spot(button, event).seconds);
    else if (button.id === 'lab-in') zoom(0.5, centre);
    else if (button.id === 'lab-out') zoom(2, centre);
    else if (button.id === 'lab-all') look(0, length());
    else if (button.id === 'lab-no') shutAsk();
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
  function fail() {
    busy(0);
    if ($('lab-problem')) $('lab-problem').hidden = false;
  }

  async function arrive() {
    hover = near = ask = listed = null;
    const lab = $('lab');
    if (!lab) {
      job++;
      sound = whole = close = average = null;
      return;
    }
    const id = lab.dataset.version;
    if (sound && sound.id === id) {
      if (!$('lab-wave').dataset.from) $('lab-wave').dataset.from = place;
      analyse().catch(fail);
      return draw();
    }
    const mine = ++job;
    sound = whole = close = average = null;
    try {
      const opened = await openSound(id);
      if (mine !== job) return;
      sound = opened;
      if (!sound.frames) return fail();
      view.from = 0;
      view.to = length();
      draw();
      await analyse();
    } catch (error) {
      if (mine <= job && $('lab') && $('lab').dataset.version === id) fail();
    }
  }

  function repaint() {
    if (!$('lab')) return;
    readColours();
    [whole, close].forEach(part => part && paint(part, 0, part.columns));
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
