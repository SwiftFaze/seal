// The drawings: each waveform as contour lines, along a lane, round the ring or small in a list. They read the page's
// data attributes and draw only when something changed, so Seal costs nothing while Live is working.
window.Contour = (function () {
  'use strict';

  const TAU = Math.PI * 2;
  const HEAD = 52;               // the room above the first lane, as .lanes has it
  const LANE = 76;
  const FLIGHT = 520;            // how long the sight takes to a new target, in ms
  const still = matchMedia('(prefers-reduced-motion: reduce)');
  const clamp = (value, low, high) => Math.max(low, Math.min(high, value));
  const clock = seconds => {
    const whole = Math.max(0, Math.floor(seconds || 0));
    return Math.floor(whole / 60) + ':' + String(whole % 60).padStart(2, '0');
  };

  // What the player and the page set; change it, then call draw().
  const state = {
    version: null,               // the version that is loaded in the deck
    at: 0,
    playing: false,
    picked: null,                // the lane in the sight
    note: null,                  // the to-do in the sight
    moment: null,                // seconds the next note will be pinned to
    marks: null,                 // section starts being set, in seconds
    day: null,                   // the canvas and day the pointer is on in a project's graph
    hover: null                  // where the pointer is on the ring while setting them, from 0 to 1
  };

  // ---- Colours and pen

  let colour = {};
  function readColours() {
    const root = document.documentElement;
    const theme = root.dataset.theme;
    const dark = theme ? theme === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
    const style = getComputedStyle(root);
    const pair = name => style.getPropertyValue(name).match(/#[0-9a-f]{6}/gi)[dark ? 1 : 0];
    colour = {
      sunk: pair('--sunk'), line: pair('--line'), strong: pair('--strong'), mid: pair('--mid'),
      ink: pair('--ink'), dim: pair('--dim'), red: pair('--drawn-red')
    };
  }

  let pen, W, H;
  function prepare(canvas) {
    const scale = Math.min(2.5, window.devicePixelRatio || 1);
    W = canvas.clientWidth;
    H = canvas.clientHeight;
    if (!W || !H) return false;
    const width = Math.round(W * scale), height = Math.round(H * scale);
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    pen = canvas.getContext('2d');
    pen.setTransform(scale, 0, 0, scale, 0, 0);
    pen.clearRect(0, 0, W, H);
    pen.lineJoin = 'round';
    return true;
  }

  function line(points, stroke, width = 1, alpha = 1, shut = false) {
    pen.globalAlpha = alpha;
    pen.strokeStyle = stroke;
    pen.lineWidth = width;
    pen.beginPath();
    points.forEach((p, i) => { if (i) pen.lineTo(p[0], p[1]); else pen.moveTo(p[0], p[1]); });
    if (shut) pen.closePath();
    pen.stroke();
    pen.globalAlpha = 1;
  }
  function dashed(pattern, drawIt) { pen.setLineDash(pattern); drawIt(); pen.setLineDash([]); }
  function text(words, x, y, fill, align = 'left', size = 12, back = null) {
    pen.font = size + 'px "DM Mono", monospace';
    pen.textAlign = align;
    pen.textBaseline = 'middle';
    if (back) {
      const width = pen.measureText(words).width + 8;
      pen.globalAlpha = 0.8;
      pen.fillStyle = back;
      pen.fillRect(align === 'left' ? x - 4 : align === 'right' ? x - width + 4 : x - width / 2, y - 9, width, 18);
      pen.globalAlpha = 1;
    }
    pen.fillStyle = fill;
    pen.fillText(words, x, y);
  }
  function corners(x, y, r, stroke, width, arm) {
    for (const [i, j] of [[1, 1], [-1, 1], [1, -1], [-1, -1]]) {
      line([[x + i * (r - arm), y + j * r], [x + i * r, y + j * r], [x + i * r, y + j * (r - arm)]], stroke, width);
    }
  }
  function square(x, y, r, full) {
    pen.fillStyle = full ? colour.ink : colour.sunk;
    pen.fillRect(x - r, y - r, 2 * r, 2 * r);
    pen.strokeStyle = colour.ink;
    pen.lineWidth = 1.3;
    pen.strokeRect(x - r, y - r, 2 * r, 2 * r);
  }
  function dot(x, y, size, fill) { pen.fillStyle = fill; pen.fillRect(x - size / 2, y - size / 2, size, size); }
  const polar = (x, y) => (turn, r) => [x + Math.sin(turn * TAU) * r, y - Math.cos(turn * TAU) * r];
  function arc(x, y, r, from, to, stroke, width = 1, alpha = 1) {
    pen.globalAlpha = alpha;
    pen.strokeStyle = stroke;
    pen.lineWidth = width;
    pen.beginPath();
    pen.arc(x, y, r, from * TAU - Math.PI / 2, to * TAU - Math.PI / 2);
    pen.stroke();
    pen.globalAlpha = 1;
  }

  // ---- The sight flies from its last target to the new one, turning, and closes round it.

  const sights = {};
  let flying = false;
  function lockOn(canvasKey, target, x, y, r) {
    const now = performance.now();
    const sight = sights[canvasKey] ||= { target: null };
    if (sight.target !== target) {
      sight.fromX = sight.x ?? x;
      sight.fromY = sight.y ?? y;
      sight.target = target;
      sight.since = now;
    }
    const part = still.matches ? 1 : clamp((now - sight.since) / FLIGHT, 0, 1);
    if (part < 1) flying = true;
    const eased = 1 - (1 - part) ** 3;
    const X = sight.fromX + (x - sight.fromX) * eased, Y = sight.fromY + (y - sight.fromY) * eased;
    const R = r + 90 * (1 - eased);
    sight.x = X;
    sight.y = Y;
    line([[0, Y], [X - R - 5, Y]], colour.red, 1, 0.28);
    line([[X + R + 5, Y], [W, Y]], colour.red, 1, 0.28);
    line([[X, 0], [X, Y - R - 5]], colour.red, 1, 0.28);
    line([[X, Y + R + 5], [X, H]], colour.red, 1, 0.28);
    pen.save();
    pen.translate(X, Y);
    pen.rotate((1 - eased) * 1.4);
    corners(0, 0, R, colour.red, 2, R * 0.55);
    pen.restore();
  }

  // ---- Loudness

  // A mastered track is loud all the way through, so each outline is stretched over its own range to show its shape.
  const smoothed = new Map();
  function smooth(outline) {
    let done = smoothed.get(outline);
    if (done) return done;
    const raw = outline.split(',').map(Number);
    const N = raw.length;
    const soft = raw.map((_, i) => {
      let sum = 0, weight = 0;
      for (let d = -6; d <= 6; d++) {
        const w = 7 - Math.abs(d);
        sum += raw[clamp(i + d, 0, N - 1)] * w;
        weight += w;
      }
      return sum / weight;
    });
    const top = Math.max(...soft, 1);
    const low = Math.min(Math.min(...soft), top * 0.75);
    done = soft.map(v => 0.12 + 0.88 * (v - low) / Math.max(1, top - low));
    if (top < 2) done = soft.map(() => 0.02);
    if (smoothed.size > 400) smoothed.clear();
    smoothed.set(outline, done);
    return done;
  }
  const waveOf = el => el.dataset.wave
    ? { version: el.dataset.version, seconds: Number(el.dataset.seconds) || 1, written: Number(el.dataset.written), loud: smooth(el.dataset.wave) }
    : null;

  // One waveform as contour lines, from x0 to x1 round the height y.
  function contour(wave, x0, x1, y, h, alpha = 1, levels = 7) {
    const width = x1 - x0, steps = Math.max(8, Math.floor(width / 3)), N = wave.loud.length;
    for (let level = 1; level <= levels; level++) {
      const f = level / levels, over = [], under = [];
      for (let j = 0; j <= steps; j++) {
        const u = j / steps, fade = Math.max(0, Math.sin(Math.PI * u)) ** 0.45;
        const loud = wave.loud[clamp(Math.floor(u * wave.written * N), 0, N - 1)];
        const tall = Math.max(0, loud * 1.15 - (1 - f) * 0.85) * fade * h;
        over.push([x0 + u * width, y - tall]);
        under.push([x0 + u * width, y + tall * (0.78 + 0.22 * Math.abs(Math.sin(level * 2.3)))]);
      }
      const outer = level === levels;
      line([...over, ...under.reverse()], colour.ink, outer ? 1.6 : 1, alpha * (outer ? 1 : 0.6), true);
    }
    if (wave.version && state.version === wave.version) {
      const share = state.at / wave.seconds / wave.written;
      if (share <= 1) line([[x0 + width * share, y - h], [x0 + width * share, y + h]], colour.red, 2);
    }
  }

  // ---- The drawings

  const DRAW = {
    lanes(canvas) {
      const box = canvas.parentElement;
      const lanes = [...box.querySelectorAll('.lane')];
      if (!lanes.length) return;
      const stages = box.dataset.stages.split('|').map(s => s.split(':'));
      const edges = stages.reduce((all, s) => [...all, all[all.length - 1] + Number(s[1])], [0]);
      const live = box.dataset.live === 'true', planned = Number(box.dataset.planned), narrow = W < 420;
      const X = percent => 26 + percent / 100 * (W - 52), Y = i => HEAD + i * LANE + LANE / 2;
      const bottom = HEAD + lanes.length * LANE, last = edges.length - 1;
      edges.forEach((e, i) => line([[X(e), HEAD - 10], [X(e), bottom]], i === last ? colour.ink : colour.strong, 1, i === last ? 0.9 : 0.4));
      if (!narrow) {
        const size = W < 620 ? 10 : 12, letter = W < 620 ? 6.1 : 7.3;
        stages.forEach(([name], i) => {
          const room = X(edges[i + 1]) - X(edges[i]);
          const label = room < name.length * letter + 2 ? name.slice(0, Math.max(3, Math.floor(room / letter) - 1)) : name;
          text(label, (X(edges[i]) + X(edges[i + 1])) / 2, HEAD - 20, colour.dim, 'center', size);
        });
      }
      const picked = box.dataset.pick === 'dock' ? lanes.findIndex(l => l.dataset.lane === state.picked) : -1;
      lanes.forEach((lane, i) => {
        const y = Y(i), x = X(Number(lane.dataset.percent)), closed = lane.dataset.closed === 'true', wave = waveOf(lane);
        if (wave) contour(wave, X(0), x, y, 34, i === picked || closed ? 1 : 0.7);
        else dashed([1.5, 4], () => line([[X(0), y - 12], [x, y - 12], [x, y + 12], [X(0), y + 12]], colour.mid, 1.2, 1, true));
        dashed([2, 5], () => line([[x, y], [X(100), y]], colour.strong, 1.2));
        if (live && !closed && x < X(planned)) dashed([5, 4], () => line([[x, y], [X(planned), y]], colour.red, 1.3));
        dot(x, y, 6, i === picked && live ? colour.red : colour.ink);
      });
      if (!live) return;
      line([[X(planned), HEAD - 10], [X(planned), bottom]], colour.red, 1.5);
      const today = narrow ? planned + '%' : 'Today ' + planned + '%';
      text(today, clamp(X(planned), 40, W - 40), narrow ? HEAD - 20 : 12, colour.red, 'center', 12, colour.sunk);
      const r = narrow ? 18 : 30;
      lanes.forEach((lane, i) => {
        if (lane.dataset.focus === 'true' && i !== picked) corners(X(Number(lane.dataset.percent)), Y(i), r - 2, colour.ink, 1.3, 7);
      });
      if (picked >= 0) lockOn('lanes ' + (box.dataset.order || ''), state.picked, X(Number(lanes[picked].dataset.percent)), Y(picked), r);
    },

    ring(canvas) {
      const wave = waveOf(canvas), setting = state.marks !== null;
      const x = W / 2, y = H / 2, R = Math.min(W * 0.8, H) * 0.37, at = polar(x, y);
      if (wave) ringLines(wave, at, R, setting);
      else {
        for (let l = 0; l < 6; l++) dashed([1.5, 6], () => arc(x, y, R * (0.3 + l * 0.11), 0, 1, colour.mid, 1.1, 0.35 + l * 0.08));
        text('No export yet', x, y, colour.dim, 'center', 13, colour.sunk);
      }
      stageArcs(canvas, x, y, R);
      if (!wave) return;
      sectionNames(wave, at, R, setting);
      if (setting) {
        if (state.hover !== null) {
          line([at(state.hover, R * 0.12), at(state.hover, R * 1.17)], colour.red, 1.8);
          const [tx, ty] = at(state.hover, R * 0.9);
          text(clock(state.hover * wave.seconds), tx, ty, colour.red, 'center', 12, colour.sunk);
        }
      } else pins(canvas, wave, at, R);
      if (state.version === wave.version) {
        const turn = state.at / wave.seconds;
        line([at(turn, R * 0.12), at(turn, R * 1.12)], colour.red, 2);
      }
    },

    wave(canvas) {
      const wave = waveOf(canvas);
      if (wave) contour(wave, 2, W - 2, H / 2, H / 2 - 2, 1, 5);
      else dashed([1.5, 5], () => line([[2, H / 2], [W - 2, H / 2]], colour.mid, 1.2));
    },

    // A project's percentage from day to day, against the dotted line of a steady pace.
    run(canvas) {
      const { days, today, due, planned } = canvas.dataset;
      const points = canvas.dataset.points.split(',').map(p => p.split(':').map(Number));
      const X = day => 1 + day / days * (W - 2), Y = percent => H - 1 - percent / 100 * (H - 7);
      const steps = points.flatMap(([day, percent], i) => i ? [[X(day), Y(points[i - 1][1])], [X(day), Y(percent)]] : [[X(day), Y(percent)]]);
      const now = X(today);
      pen.fillStyle = colour.line;
      pen.beginPath();
      [[X(0), Y(0)], ...steps, [now, Y(0)]].forEach(p => pen.lineTo(p[0], p[1]));
      pen.fill();
      line([[0, Y(0)], [W, Y(0)]], colour.strong);
      dashed([3, 5], () => line([[X(0), steps[0][1]], [X(Math.max(due, 0)), Y(100)]], colour.mid));
      line(steps, colour.ink, 1.5);
      line([[now, 0], [now, H]], colour.red, 1.5);
      if (state.day && state.day.canvas === canvas) {
        const { day, percent, planned: plan } = state.day;
        line([[X(day), 0], [X(day), H]], colour.mid);
        dot(X(day), Y(plan), 5, colour.mid);
        if (percent !== null) dot(X(day), Y(percent), 7, colour.ink);
      }
      const left = now > W - 110;
      text('planned ' + planned + '%', now + (left ? -8 : 8), H - 14, colour.dim, left ? 'right' : 'left');
    },

    waves(canvas) {
      const all = canvas.dataset.waves ? canvas.dataset.waves.split(';') : [''];
      const room = W / all.length;
      all.forEach((outline, i) => {
        if (outline) contour({ loud: smooth(outline), written: 1 }, room * i + 2, room * (i + 1) - 6, H / 2, H / 2 - 2, 0.9, 4);
        else dashed([1.5, 5], () => line([[room * i + 2, H / 2], [room * (i + 1) - 6, H / 2]], colour.mid, 1.2));
      });
    }
  };

  // The waveform goes once round as 26 lines; the part that isn't written yet is dotted.
  function ringLines(wave, at, R, setting) {
    const LINES = 26, N = wave.loud.length, end = setting ? 1 : wave.written;
    for (let l = 0; l < LINES; l++) {
      const f = l / (LINES - 1), points = [];
      for (let i = 0; i <= N; i++) {
        const turn = i / N;
        const loud = turn < end || end === 1 ? joined(wave.loud, i) : 0.05;
        const drift = Math.sin(turn * TAU * 3 + l * 0.23) * 0.012 + Math.sin(turn * TAU * 5 - l * 0.31) * 0.009;
        points.push(at(turn, R * (0.12 + f * 0.4 + f * f * loud * 0.62 + drift * f * 1.6)));
      }
      const main = l % 5 === 0 || l === LINES - 1, cut = Math.round(end * N);
      line(points.slice(0, cut + 1), colour.ink, main ? 1.5 : 0.9, (main ? 0.95 : 0.45) * (setting ? 0.6 : 1));
      if (end < 1) dashed([2, 5], () => line(points.slice(cut), colour.mid, 1, 0.5));
    }
  }
  // Where the end of the track meets its start, the two run into each other.
  function joined(loud, i) {
    const N = loud.length, seam = 5, meet = (loud[0] + loud[N - 1]) / 2;
    if (i < seam) return meet + (loud[i] - meet) * i / seam;
    if (i > N - seam) return meet + (loud[Math.min(i, N - 1)] - meet) * (N - i) / seam;
    return loud[i];
  }

  function stageArcs(canvas, x, y, R) {
    const arcs = canvas.dataset.arcs.split('|').map(s => s.split(':').map(Number));
    const whole = arcs.reduce((sum, a) => sum + a[0], 0);
    let from = 0;
    for (const [worth, filled] of arcs) {
      const a = from / whole + 0.004, z = (from + worth) / whole - 0.004;
      arc(x, y, R * 1.12, a, z, colour.strong);
      if (filled) arc(x, y, R * 1.12, a, a + (z - a) * filled / 100, colour.ink, 3);
      from += worth;
    }
  }

  const sections = () => [...document.querySelectorAll('[data-section]')]
    .map(el => ({ name: el.dataset.section, start: el.dataset.start === undefined ? null : Number(el.dataset.start) }));

  function sectionNames(wave, at, R, setting) {
    const all = sections();
    const starts = setting ? state.marks : all.map(s => s.start);
    starts.forEach((start, i) => {
      if (start === null || !all[i] || start >= wave.seconds) return;
      const a = start / wave.seconds;
      const next = starts.slice(i + 1).find(s => s !== null);
      const z = setting || next === undefined ? 1 : Math.min(1, next / wave.seconds);
      line([at(a, setting ? R * 0.12 : R * 1.06), at(a, R * 1.17)], setting ? colour.ink : colour.mid, setting ? 1.4 : 1);
      const turn = setting ? a + 0.012 : (a + z) / 2, side = Math.sin(turn * TAU);
      const [tx, ty] = at(turn, R * (setting ? 1.23 : 1.19));
      text(all[i].name, tx, ty, setting ? colour.ink : colour.dim, side > 0.3 ? 'left' : side < -0.3 ? 'right' : 'center', 11, colour.sunk);
    });
  }

  // To-dos sit at their moment, outside the circle.
  let hits = [];
  function pins(canvas, wave, at, R) {
    hits = [];
    let chosen = null;
    document.querySelectorAll('[data-pin]').forEach(el => {
      const seconds = Number(el.dataset.at);
      if (seconds > wave.seconds) return;
      const turn = seconds / wave.seconds, done = el.classList.contains('done'), picked = el.dataset.note === state.note;
      const [px, py] = at(turn, R * 1.3);
      line([at(turn, R * 0.5), [px, py]], picked ? colour.red : colour.ink, 1, done ? 0.3 : 0.8);
      pen.globalAlpha = done ? 0.55 : 1;
      square(px, py, 5, done);
      pen.globalAlpha = 1;
      text(clock(seconds), px + (picked ? 20 : 11), py - 12, picked ? colour.red : colour.dim, 'left', 11, colour.sunk);
      hits.push({ x: px, y: py, note: el.dataset.note });
      if (picked) chosen = [px, py];
    });
    if (chosen) lockOn('ring ' + canvas.dataset.track, state.note, chosen[0], chosen[1], 13);
    if (state.moment !== null && state.version !== wave.version) {
      const turn = state.moment / wave.seconds;
      line([at(turn, R * 0.12), at(turn, R * 1.12)], colour.red, 1.2);
    }
    if (state.moment !== null) {
      const turn = state.moment / wave.seconds, [px, py] = at(turn, R * 1.3);
      line([at(turn, R * 1.12), [px, py]], colour.ink, 1.5);
      text(clock(state.moment), px + (turn > 0.5 ? -8 : 8), py, colour.ink, turn > 0.5 ? 'right' : 'left', 12, colour.sunk);
    }
  }

  // ---- When to draw

  let asked = false;
  function draw() {
    if (asked) return;
    asked = true;
    requestAnimationFrame(frame);
  }

  function frame() {
    asked = false;
    flying = false;
    document.querySelectorAll('canvas[data-draw]').forEach(canvas => {
      const box = canvas.getBoundingClientRect();
      if (box.bottom < 0 || box.top > innerHeight) { canvas.drawn = null; return; }
      const small = canvas.dataset.draw === 'wave' || canvas.dataset.draw === 'waves' || canvas.dataset.draw === 'run';
      const mine = small && canvas.dataset.version !== undefined && canvas.dataset.version === state.version;
      const now = [stamp, canvas.clientWidth, canvas.clientHeight, mine ? state.at : '', state.day && state.day.canvas === canvas ? state.day.day : ''].join();
      if (small && canvas.drawn === now) return;
      if (!prepare(canvas)) return;
      canvas.drawn = now;
      DRAW[canvas.dataset.draw](canvas);
    });
    if (flying) draw();
  }

  // Colours or fonts changed, so the small drawings are out of date as well.
  let stamp = 0;
  function refresh() { stamp++; readColours(); draw(); }

  readColours();
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', refresh);
  document.addEventListener('seal:theme', refresh);
  document.fonts.load('12px "DM Mono"').then(refresh);
  window.addEventListener('resize', draw);
  window.addEventListener('scroll', draw, { passive: true });

  return {
    state, draw, clock, sections,
    colours: () => colour,
    /** The day the pointer is on, how far the project was then, or null for a day to come, and the plan for it. */
    onRun(canvas, event) {
      const box = canvas.getBoundingClientRect(), { days, today, due } = canvas.dataset;
      const points = canvas.dataset.points.split(',').map(p => p.split(':').map(Number)), first = points[0][1];
      const day = Math.round(clamp((event.clientX - box.left - 1) / (box.width - 2), 0, 1) * days);
      const reached = points.filter(p => p[0] <= day).pop();
      const planned = Math.round(first + (100 - first) * clamp(day / Math.max(due, 1), 0, 1));
      state.day = { canvas, day, planned, percent: day > Number(today) ? null : reached[1] };
      draw();
      return state.day;
    },
    /** Where on the ring the pointer is, as a share of the track, and the to-do under it if there is one. */
    onRing(canvas, event) {
      const box = canvas.getBoundingClientRect(), x = event.clientX - box.left, y = event.clientY - box.top;
      const near = hits.map(h => ({ note: h.note, far: Math.hypot(h.x - x, h.y - y) })).filter(h => h.far < 18).sort((a, b) => a.far - b.far)[0];
      return { turn: (Math.atan2(x - box.width / 2, box.height / 2 - y) / TAU + 1) % 1, note: near ? near.note : null };
    }
  };
})();
