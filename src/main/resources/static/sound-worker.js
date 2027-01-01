// Works out one tile of the player's picture at a time, next to the page, so that it scrolls and plays on meanwhile.
'use strict';
importScripts('/sound.js');

const { PIECE, ROWS, open, unpacked, mono, measure, levelOf } = self.SealSound;
let sound = null, voice = null;

/** Brings the pieces between two frames, and the next one early. Nothing to wait for when they are here. */
function need(from, to) {
  const last = Math.floor((sound.frames - 1) / PIECE);
  const first = Math.max(0, Math.floor(from / PIECE)), end = Math.min(last, Math.floor(to / PIECE)), missing = [];
  for (let i = first; i <= end; i++) if (!sound.get(i)) missing.push(sound.want(i));
  if (!missing.length) return null;
  for (let i = end + 1; i <= Math.min(last, end + 2); i++) sound.want(i).catch(() => {});
  return Promise.all(missing);
}

/** The highest and lowest point of every column, for the waveform. */
async function outline(first, step, count) {
  const high = new Float32Array(count), low = new Float32Array(count), end = Math.min(sound.frames, Math.ceil(first + step * count));
  for (let p = Math.floor(first / PIECE); p * PIECE < end; p++) {
    if (!sound.get(p)) await need(p * PIECE, p * PIECE);
    const { left, right } = sound.get(p) || await sound.want(p);
    for (let i = Math.max(0, Math.floor(first) - p * PIECE), stop = Math.min(left.length, end - p * PIECE); i < stop; i++) {
      const c = Math.min(count - 1, Math.max(0, Math.floor((p * PIECE + i - first) / step)));
      const top = left[i] > right[i] ? left[i] : right[i], bottom = left[i] > right[i] ? right[i] : left[i];
      if (top > high[c]) high[c] = top;
      if (bottom < low[c]) low[c] = bottom;
    }
  }
  return { high, low };
}

async function tile({ first, step, count }) {
  const { high, low } = await outline(first, step, count);
  const { plain, levels } = await measure(sound, voice, first, step, count, need);
  const shades = new Uint8Array(count * ROWS), sum = new Float32Array(ROWS);
  for (let c = 0; c < count; c++) {
    for (let row = 0; row < ROWS; row++) {
      shades[c * ROWS + row] = Math.round(levelOf(levels[c * ROWS + row], row) * 255);
      sum[row] += plain[c * ROWS + row];
    }
  }
  return { shades, sum, high, low };
}

self.onmessage = async ({ data }) => {
  try {
    if (data.open) {
      sound = data.left ? unpacked(data.rate, data.left, data.right) : await open(data.open, 24);
      voice = mono(sound);
      return self.postMessage({ ready: true });
    }
    const made = await tile(data);
    self.postMessage({ key: data.key, ...made }, [made.shades.buffer, made.sum.buffer, made.high.buffer, made.low.buffer]);
  } catch (error) {
    self.postMessage({ key: data.key, failed: String(error) });
  }
};
