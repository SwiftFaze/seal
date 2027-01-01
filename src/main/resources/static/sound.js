// Reading a recording and working out what sounds in it. The player page uses this for the moment you hear, and its
// workers (sound-worker.js) for the picture of the whole.
self.SealSound = (function () {
  'use strict';

  const clamp = (value, low, high) => Math.max(low, Math.min(high, value));

  // ---- Reading, a piece at a time, so the length of a recording doesn't matter

  const PIECE = 1 << 17;         // frames in a piece, about three seconds and 1 MB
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

  /** A recording that is all in memory already. */
  function unpacked(rate, left, right) {
    const get = i => ({ left: left.subarray(i * PIECE, (i + 1) * PIECE), right: right.subarray(i * PIECE, (i + 1) * PIECE) });
    return { rate, frames: left.length, get, want: async i => get(i), left, right };
  }

  /** A WAV by its pieces: get() gives one that is here, want() brings it. Null when the file is no WAV. */
  async function open(url, keep) {
    const head = await bytes(url, 0, HEAD - 1);
    const wav = wavFormat(head.data, head.whole);
    if (!wav) return null;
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
        while (here.size > keep) here.delete(here.keys().next().value);
        return here.get(i);
      }).finally(() => coming.delete(i));
      coming.set(i, asked);
      return asked;
    };
    return { rate: wav.rate, frames: wav.frames, get, want };
  }

  /** Copies frames out of the pieces that are here; false when one is missing. Before the start and after the end is silence. */
  function copy(sound, from, count, left, right) {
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

  // ---- Frequencies

  const LOWEST = 20, HIGHEST = 20000, ROWS = 512;
  const OCTAVES = Math.log2(HIGHEST / LOWEST);
  const hertzAt = share => LOWEST * (HIGHEST / LOWEST) ** share;
  const shareOf = hertz => Math.log(hertz / LOWEST) / Math.log(HIGHEST / LOWEST);

  // A long window tells low notes apart and a short one keeps the highs in time, so each range has its own. They overlap
  // by an octave, and so no edge shows. Everything below 2 kHz is worked out from every 8th sample, which is far less work.
  const THIN = 8, TAPS = 96, BLOCK = 512;      // samples to one, the length of the filter, thinned samples in a block
  const CLOSE = [[8192, 110], [4096, 450], [2048, 1700], [1024, Infinity]];          // frames, and up to which frequency
  const FAR = [[16384, 150], [8192, 600], [4096, 1700], [2048, 6000], [1024, Infinity]];

  /** How much each row takes from each range. */
  const shares = new Map();
  function sharesOf(bands) {
    if (shares.has(bands)) return shares.get(bands);
    const above = (row, edge) => edge === undefined ? 1 : clamp(Math.log2(hertzAt((row + 0.5) / ROWS) / edge) + 0.5, 0, 1);
    const all = bands.map(([, top], b) => Float32Array.from({ length: ROWS }, (_, row) =>
      above(row, b ? bands[b - 1][1] : undefined) * (top === Infinity ? 1 : 1 - above(row, top))));
    shares.set(bands, all);
    return all;
  }

  const plans = {};
  function plan(n) {
    if (plans[n]) return plans[n];
    const shape = new Float32Array(n), slope = new Float32Array(n), lean = new Float32Array(n);
    const cos = new Float32Array(n / 2), sin = new Float32Array(n / 2), turned = new Uint32Array(n), bits = Math.log2(n);
    for (let i = 0; i < n; i++) {
      shape[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / n);
      slope[i] = Math.PI / n * Math.sin(2 * Math.PI * i / n);
      lean[i] = (i - n / 2) * shape[i];
      for (let b = 0; b < bits; b++) if (i >> b & 1) turned[i] |= 1 << bits - 1 - b;
    }
    for (let i = 0; i < n / 2; i++) { cos[i] = Math.cos(2 * Math.PI * i / n); sin[i] = -Math.sin(2 * Math.PI * i / n); }
    const room = () => new Float32Array(n);
    return plans[n] = { n, shape, slope, lean, cos, sin, turned, re: room(), im: room(), re2: room(), im2: room(), left: room(), right: room(), part: room(), power: new Float32Array(n / 2 + 1) };
  }

  /** The Fourier transform of what was put in re and im in turned order. */
  function transform({ n, cos, sin }, re, im) {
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
  }

  /** The recording in mono: as it is, or every 8th sample with the highs taken off first. */
  function mono(sound) {
    const blocks = new Map(), filter = new Float32Array(TAPS);
    let sum = 0;
    for (let t = 0; t < TAPS; t++) {
      const x = (t - (TAPS - 1) / 2) / THIN;
      sum += filter[t] = Math.sin(Math.PI * x) / (Math.PI * x) * (0.5 - 0.5 * Math.cos(2 * Math.PI * (t + 0.5) / TAPS));
    }
    for (let t = 0; t < TAPS; t++) filter[t] /= sum;
    const size = BLOCK * THIN + TAPS, left = new Float32Array(size), right = new Float32Array(size);
    function block(b) {
      let thin = blocks.get(b);
      if (thin) return thin;
      if (!copy(sound, b * BLOCK * THIN - TAPS / 2, size, left, right)) return null;
      thin = new Float32Array(BLOCK);
      for (let j = 0; j < BLOCK; j++) {
        let value = 0;
        for (let t = 0, at = j * THIN; t < TAPS; t++, at++) value += filter[t] * (left[at] + right[at]);
        thin[j] = value / 2;
      }
      if (blocks.size >= 128) blocks.delete(blocks.keys().next().value);
      blocks.set(b, thin);
      return thin;
    }
    return {
      thinned(from, count, out) {
        for (let i = 0; i < count;) {
          const b = Math.floor((from + i) / BLOCK), at = from + i - b * BLOCK, some = Math.min(count - i, BLOCK - at), thin = block(b);
          if (!thin) return false;
          out.set(thin.subarray(at, at + some), i);
          i += some;
        }
        return true;
      },
      plain(from, count, out, p) {
        if (!copy(sound, from, count, p.left, p.right)) return false;
        for (let i = 0; i < count; i++) out[i] = (p.left[i] + p.right[i]) / 2;
        return true;
      }
    };
  }

  /** Adds the power of each bin, a row at a time: between two bins for the lows, the loudest of several for the highs. */
  function spread(power, n, rate, share, out, at, weight) {
    for (let row = 0; row < ROWS; row++) {
      if (!share[row]) continue;
      const low = hertzAt(row / ROWS) * n / rate, high = hertzAt((row + 1) / ROWS) * n / rate;
      let most = 0;
      if (high - low < 1) {
        const middle = (low + high) / 2, k = Math.floor(middle);
        if (k < n / 2) most = power[k] * (1 - middle + k) + power[k + 1] * (middle - k);
      } else for (let k = Math.floor(low); k <= high && k < n / 2; k++) most = Math.max(most, power[k]);
      out[at + row] += most * share[row] * weight;
    }
  }

  const MARGIN = BLOCK * THIN + TAPS;      // the thinned sound is made in whole blocks, so a window reaches this much further
  const SHARP = [1000, 2500];    // up to where the sharp picture is used, and from where only the plain one
  const GLOW = 10 ** -1.6;       // how much of the plain one stays under the sharp one: 16 dB less
  const soft = Float32Array.from({ length: ROWS }, (_, row) => clamp(Math.log2(hertzAt((row + 0.5) / ROWS) / SHARP[0]) / Math.log2(SHARP[1] / SHARP[0]), 0, 1));

  /**
   * The loudness of `count` columns of `step` frames, from frame `first` on. A window smears each sound over its own
   * length and width. Below 2 kHz that is undone: how the phase turns tells at which frequency and moment the power in a
   * bin really was, and it is moved there ("reassignment"). `need` brings the frames of a column, when they can be waited
   * for. Gives the power of both pictures, or null when a frame is missing.
   */
  async function measure(sound, voice, first, step, count, need) {
    return finish(await gather(sound, voice, first, step, count, need), step, count);
  }

  function bandsFor(step) { return step > 4000 ? FAR : CLOSE; }

  function* work(sound, voice, first, step, count, plain, sharp) {
    const bands = bandsFor(step), share = sharesOf(bands), reach = bands[0][0] / 2;
    const extra = Math.min(64, Math.ceil(reach / 2 / step));
    for (let c = -extra; c < count + extra; c++) {
      const middle = first + (c + 0.5) * step, inside = c >= 0 && c < count;
      yield [middle - step / 2 - reach - MARGIN, middle + step / 2 + reach + MARGIN];
      for (let b = 0; b < bands.length; b++) {
        const [frames, top] = bands[b], low = top <= 2000, thin = low ? THIN : 1, n = frames / thin, rate = sound.rate / thin;
        if (!low && !inside) continue;
        const looks = clamp(Math.round(step / (frames / 2)), 1, 4), p = plan(n);
        for (let l = 0; l < looks; l++) {
          const centre = Math.round((middle + ((l + 0.5) / looks - 0.5) * step) / thin);
          if (!(low ? voice.thinned(centre - n / 2, n, p.part) : voice.plain(centre - n / 2, n, p.part, p))) return false;
          for (let i = 0; i < n; i++) {
            const to = p.turned[i];
            p.re[to] = p.part[i] * p.shape[i];
            p.im[to] = low ? p.part[i] * p.slope[i] : 0;
            if (low) { p.re2[to] = p.part[i] * p.lean[i]; p.im2[to] = 0; }
          }
          transform(p, p.re, p.im);
          if (low) transform(p, p.re2, p.im2);
          const scale = 16 / n / n;
          for (let k = 0; k < n / 2; k++) {
            if (!low) { p.power[k] = (p.re[k] ** 2 + p.im[k] ** 2) * scale; continue; }
            // Two real signals went in as one, and come apart again by their symmetry.
            const m = (n - k) % n;
            const xr = (p.re[k] + p.re[m]) / 2, xi = (p.im[k] - p.im[m]) / 2, dr = (p.im[k] + p.im[m]) / 2, di = (p.re[m] - p.re[k]) / 2;
            const size = xr * xr + xi * xi;
            p.power[k] = size * scale;
            if (size * scale < 1e-10) continue;
            const hertz = (k / n - (di * xr - dr * xi) / size / (2 * Math.PI)) * rate;
            const late = (p.re2[k] * xr + p.im2[k] * xi) / size * thin;
            if (hertz < LOWEST || Math.abs(late) > frames / 2) continue;
            const column = Math.floor((centre * thin + late - first) / step), row = shareOf(hertz) * ROWS - 0.5, whole = Math.floor(row);
            if (column < 0 || column >= count || whole < 0 || whole >= ROWS - 1) continue;
            const some = p.power[k] * share[b][whole] / 1.5 / looks;
            sharp[column * ROWS + whole] += some * (1 - row + whole);
            sharp[column * ROWS + whole + 1] += some * (row - whole);
          }
          if (inside) spread(p.power, n, rate, share[b], plain, c * ROWS, 1 / looks);
        }
      }
    }
    return true;
  }

  async function gather(sound, voice, first, step, count, need) {
    const plain = new Float32Array(count * ROWS), sharp = new Float32Array(count * ROWS), steps = work(sound, voice, first, step, count, plain, sharp);
    for (let next = steps.next(); ; next = steps.next()) {
      if (next.done) return next.value ? { plain, sharp } : null;
      const wait = need(next.value[0], next.value[1]);
      if (wait) await wait;
    }
  }

  /** Joins the two pictures: fine lines with a glow round them for the lows, the plain one for the highs. In dB. */
  function finish(found, step, count) {
    if (!found) return null;
    const { plain, sharp } = found, out = new Float32Array(count * ROWS), rate = Math.log(HIGHEST / LOWEST) / ROWS;
    const at = (c, row) => c < 0 || c >= count || row < 0 || row >= ROWS ? 0 : sharp[c * ROWS + row];
    const across = (c, row) => at(c, row) / 2 + (at(c, row - 1) + at(c, row + 1)) / 4;
    const bins = Float32Array.from({ length: ROWS }, (_, row) => Math.max(1, hertzAt(row / ROWS) * rate / 11));
    for (let c = 0; c < count; c++) {
      for (let row = 0; row < ROWS; row++) {
        const base = plain[c * ROWS + row], high = 10 * Math.log10(base + 1e-12);
        if (soft[row] === 1) { out[c * ROWS + row] = high; continue; }
        let fine = across(c, row);
        if (step < 1024) fine = fine / 2 + (across(Math.max(0, c - 1), row) + across(Math.min(count - 1, c + 1), row)) / 4;
        const low = 10 * Math.log10(Math.max(fine * 2 / bins[row], base * GLOW) + 1e-12);
        out[c * ROWS + row] = low + (high - low) * soft[row];
      }
    }
    return { plain, levels: out };
  }

  /** One moment, from what is here; null when something is missing. */
  function moment(sound, voice, frame) {
    const plain = new Float32Array(ROWS), sharp = new Float32Array(ROWS), steps = work(sound, voice, frame - 1024, 2048, 1, plain, sharp);
    let next = steps.next();
    while (!next.done) next = steps.next();
    return next.value ? finish({ plain, sharp }, 2048, 1) : null;
  }

  // ---- How dark it is drawn. Music falls off towards the highs, so what is shown rises with the frequency.

  const QUIET = -70, LOUD = -12, RISE = 3.5;         // dB, dB, dB per octave
  const levelOf = (db, row) => clamp((db + RISE * (row / ROWS * OCTAVES - 2) - QUIET) / (LOUD - QUIET), 0, 1);

  return { PIECE, ROWS, clamp, open, unpacked, copy, mono, measure, moment, hertzAt, shareOf, levelOf };
})();
