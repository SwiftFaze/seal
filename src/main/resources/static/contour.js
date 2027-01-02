// The drawings: each waveform as contour lines in a list, a project's progress, and the sight. They read the page's
// data attributes and draw only when something changed, so Seal costs nothing while Live is working.
window.Contour = (function () {
  'use strict';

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
    note: null,                  // the to-do in the sight
    moment: null,                // seconds the next note will be pinned to
    marks: null,                 // section starts being set, in seconds
    day: null                    // the canvas and day the pointer is on in a project's graph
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
  function dot(x, y, size, fill) { pen.fillStyle = fill; pen.fillRect(x - size / 2, y - size / 2, size, size); }
  // ---- The sight flies from its last target to the new one, turning, and closes round it.

  const sights = {};
  let flying = false;
  function lockOn(canvasKey, target, x, y, r, stroke = colour.red) {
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
    line([[0, Y], [X - R - 5, Y]], stroke, 1, 0.28);
    line([[X + R + 5, Y], [W, Y]], stroke, 1, 0.28);
    line([[X, 0], [X, Y - R - 5]], stroke, 1, 0.28);
    line([[X, Y + R + 5], [X, H]], stroke, 1, 0.28);
    pen.save();
    pen.translate(X, Y);
    pen.rotate((1 - eased) * 1.4);
    corners(0, 0, R, stroke, 2, R * 0.55);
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

  const sections = () => [...document.querySelectorAll('[data-section]')]
    .map(el => ({ name: el.dataset.section, start: el.dataset.start === undefined ? null : Number(el.dataset.start), done: el.dataset.done === 'true' }));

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
    /** The sight on another canvas; true while it still flies there. */
    sightOn(canvasPen, width, height, target, x, y, stroke) {
      pen = canvasPen;
      W = width;
      H = height;
      flying = false;
      lockOn('player', target, x, y, 13, stroke);
      return flying;
    },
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
    }
  };
})();
