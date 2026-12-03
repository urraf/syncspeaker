/* SyncSpeaker site: the live sync demo, the optional synth beat, and small scroll effects. */
(() => {
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;

  /* ---------------------------------------------------------------- nav + reveal */
  const nav = $("#nav");
  const onScroll = () => nav.classList.toggle("scrolled", scrollY > 20);
  addEventListener("scroll", onScroll, { passive: true });
  onScroll();

  const io = new IntersectionObserver((entries) => {
    for (const e of entries) if (e.isIntersecting) { e.target.classList.add("in"); io.unobserve(e.target); }
  }, { threshold: 0.15, rootMargin: "0px 0px -40px 0px" });
  $$(".reveal").forEach((el) => io.observe(el));

  /* ---------------------------------------------------------------- the music (shared by visuals + audio) */
  const BPM = 118;
  const SPB = 60 / BPM; // seconds per beat
  const SONG_START = 72; // the demo song starts at 1:12
  const SONG_LEN = 228; // 3:48

  // Level of 7 frequency bands at song time t (seconds). Mirrors the synth pattern below.
  function bands(t) {
    const beat = t / SPB;
    const ph = beat - Math.floor(beat);
    const kick = Math.exp(-ph * 7);
    const off = (beat + 0.5) % 1;
    const hat = Math.exp(-off * 12);
    const snare = Math.floor(beat) % 2 === 1 ? Math.exp(-ph * 5) : 0;
    const e8 = (t / (SPB / 2)) % 1;
    const pluck = Math.exp(-e8 * 6);
    const w = Math.sin(t * 3.1) * 0.06;
    return [
      0.18 + 0.82 * kick,
      0.22 + 0.6 * kick + 0.15 * pluck + w,
      0.25 + 0.5 * snare + 0.22 * pluck,
      0.22 + 0.55 * pluck - w,
      0.2 + 0.42 * pluck + 0.3 * hat,
      0.14 + 0.66 * hat + 0.25 * snare,
      0.1 + 0.5 * hat * (0.6 + 0.4 * Math.sin(beat * 2.1)),
    ].map((v) => Math.min(1, Math.max(0.08, v)));
  }

  const fmt = (s) => {
    s = Math.max(0, Math.floor(s));
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  };

  /* ---------------------------------------------------------------- phones */
  const tpl = $("#phone-tpl");
  const PEOPLE = [
    { name: "Aman", host: true },
    { name: "Riya" },
    { name: "Kabir" },
    { name: "Zoya" },
    { name: "Dev" },
  ];

  function makePhone(person, withTag) {
    const el = tpl.content.firstElementChild.cloneNode(true);
    if (!person.host) {
      $(".chip-t", el).textContent = "In sync with host";
      $(".p-pill", el).textContent = "Leave";
    }
    const tag = $(".tag", el);
    if (withTag) tag.innerHTML = person.host ? `<b>${person.name}</b>· host` : `<b>${person.name}</b><span class="ms"></span>`;
    else tag.remove();
    return {
      el,
      person,
      bars: $$(".art-eq i", el),
      fill: $(".seek .fill", el),
      knob: $(".seek .knob", el),
      now: $(".t-now", el),
      ring: $(".ring", el),
      ms: $(".ms", el),
      offset: 0,
      lastBeat: -1,
      lastSec: -1,
    };
  }

  const stagePhones = PEOPLE.map((p, i) => {
    const ph = makePhone(p, true);
    ph.el.dataset.i = i;
    $("#phones").appendChild(ph.el);
    return ph;
  });
  const feature = makePhone(PEOPLE[0], false);
  const featureHost = $("#feature-phone");
  featureHost.append(...feature.el.childNodes);
  Object.assign(feature, {
    el: featureHost,
    bars: $$(".art-eq i", featureHost),
    fill: $(".seek .fill", featureHost),
    knob: $(".seek .knob", featureHost),
    now: $(".t-now", featureHost),
    ring: null,
    ms: null,
  });

  /* visibility: only animate what's on screen */
  const visible = new Set();
  const vis = new IntersectionObserver((entries) => {
    for (const e of entries) e.isIntersecting ? visible.add(e.target) : visible.delete(e.target);
  });
  const stage = $("#stage");
  vis.observe(stage);
  vis.observe(featureHost);

  function drawPhone(ph, t, ringOn) {
    const b = bands(t);
    for (let i = 0; i < ph.bars.length; i++) ph.bars[i].style.transform = `scaleY(${b[i].toFixed(3)})`;
    const pos = (SONG_START + Math.max(0, t)) % SONG_LEN;
    const pct = (pos / SONG_LEN) * 100;
    ph.fill.style.width = pct + "%";
    ph.knob.style.left = pct + "%";
    const sec = Math.floor(pos);
    if (sec !== ph.lastSec) { ph.lastSec = sec; ph.now.textContent = fmt(pos); }
    const beat = Math.floor(t / SPB);
    if (ringOn && ph.ring && beat !== ph.lastBeat && t > 0) {
      ph.ring.animate(
        [{ transform: "translate(-50%,-50%) scale(.62)", opacity: 0.55 }, { transform: "translate(-50%,-50%) scale(1.55)", opacity: 0 }],
        { duration: 1100, easing: "cubic-bezier(.2,.6,.3,1)" }
      );
    }
    ph.lastBeat = beat;
  }

  /* ---------------------------------------------------------------- the story: join → lock in → stay in sync → hiccup → … */
  const readout = $("#readout");
  const rText = $(".r-text", readout);
  let state = "join";
  let stateAt = 0;
  let hiccupWho = null;

  function setState(s, now) { state = s; stateAt = now; }

  function startStory(now) {
    stagePhones.forEach((p, i) => { p.offset = i === 0 ? 0 : 0.12 + Math.random() * 0.3; });
    // make sure they are clearly apart from each other
    stagePhones[2].offset = Math.max(stagePhones[2].offset, stagePhones[1].offset + 0.09);
    setState("join", now);
  }

  function story(now, dt) {
    const guests = stagePhones.slice(1);
    const maxOff = Math.max(...guests.map((p) => p.offset));
    if (state === "join") {
      rText.textContent = "4 friends joined · out of sync";
      readout.classList.remove("ok");
      if (now - stateAt > 2.2) setState("lock", now);
    } else if (state === "lock") {
      const k = Math.exp(-dt / 0.38);
      guests.forEach((p) => { p.offset *= k; if (p.offset < 0.0004) p.offset = 0; });
      rText.textContent = hiccupWho
        ? `Wi-Fi hiccup on ${hiccupWho}'s phone · catching up ${Math.round(maxOff * 1000)} ms`
        : `Locking in · ${Math.round(maxOff * 1000)} ms apart`;
      if (maxOff === 0) { hiccupWho = null; setState("sync", now); }
    } else if (state === "sync") {
      const jitter = (0.2 + 0.15 * Math.sin(now * 1.3)).toFixed(1);
      rText.textContent = `All 5 phones in sync · ±${jitter} ms`;
      readout.classList.add("ok");
      if (now - stateAt > 9) {
        const p = guests[Math.floor(Math.random() * guests.length)];
        p.offset = 0.16 + Math.random() * 0.08;
        hiccupWho = p.person.name;
        readout.classList.remove("ok");
        setState("lock", now);
      }
    }
    for (const p of guests) {
      if (!p.ms) continue;
      const ms = p.offset * 1000;
      const ok = ms < 1;
      p.ms.classList.toggle("ok", ok);
      p.ms.textContent = ok ? "in sync" : `+${Math.round(ms)} ms`;
    }
  }

  /* ---------------------------------------------------------------- audio: one synth "phone" per phone, panned */
  const audio = { on: false, ctx: null, base: 0, next: [], buses: [], noise: null, master: null };
  const CHORDS = [
    [220.0, 261.63, 329.63, 440.0], // Am
    [174.61, 220.0, 261.63, 349.23], // F
    [261.63, 329.63, 392.0, 523.25], // C
    [196.0, 246.94, 293.66, 392.0], // G
  ];
  const ROOTS = [55.0, 43.65, 65.41, 49.0];
  const ARP = [0, 2, 1, 3];
  const STEP = SPB / 4; // 16th notes

  function initAudio() {
    const ctx = new (window.AudioContext || window.webkitAudioContext)({ latencyHint: "interactive" });
    audio.ctx = ctx;
    const comp = ctx.createDynamicsCompressor();
    comp.threshold.value = -14; comp.ratio.value = 4; comp.attack.value = 0.003; comp.release.value = 0.2;
    const master = ctx.createGain();
    master.gain.value = 0.9;
    comp.connect(master).connect(ctx.destination);
    audio.master = master;
    audio.buses = stagePhones.map((_, i) => {
      const g = ctx.createGain();
      g.gain.value = 0.2;
      const pan = ctx.createStereoPanner ? ctx.createStereoPanner() : null;
      if (pan) { pan.pan.value = [0, -0.45, 0.45, -0.85, 0.85][i]; g.connect(pan).connect(comp); } else g.connect(comp);
      return g;
    });
    const len = ctx.sampleRate;
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1;
    audio.noise = buf;
  }

  function env(g, t, peak, decay, attack = 0.002) {
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(peak, t + attack);
    g.gain.exponentialRampToValueAtTime(0.0001, t + decay);
  }
  function kick(t, out) {
    const c = audio.ctx, o = c.createOscillator(), g = c.createGain();
    o.frequency.setValueAtTime(155, t);
    o.frequency.exponentialRampToValueAtTime(42, t + 0.13);
    env(g, t, 1.0, 0.38);
    o.connect(g).connect(out); o.start(t); o.stop(t + 0.4);
  }
  function noiseHit(t, out, type, freq, peak, decay) {
    const c = audio.ctx, s = c.createBufferSource(), f = c.createBiquadFilter(), g = c.createGain();
    s.buffer = audio.noise; f.type = type; f.frequency.value = freq;
    env(g, t, peak, decay, 0.001);
    s.connect(f).connect(g).connect(out); s.start(t, Math.random() * 0.5); s.stop(t + decay + 0.02);
  }
  function tone(t, out, type, f0, peak, decay, cutoff) {
    const c = audio.ctx, o = c.createOscillator(), g = c.createGain(), f = c.createBiquadFilter();
    o.type = type; o.frequency.value = f0;
    f.type = "lowpass"; f.frequency.value = cutoff; f.Q.value = 3;
    env(g, t, peak, decay, 0.004);
    o.connect(f).connect(g).connect(out); o.start(t); o.stop(t + decay + 0.05);
  }
  function playStep(s, t, out) {
    const st = ((s % 32) + 32) % 32;
    const chord = Math.floor(st / 8);
    if (st % 4 === 0) kick(t, out);
    if (st % 8 === 4) { noiseHit(t, out, "bandpass", 1900, 0.55, 0.18); tone(t, out, "triangle", 190, 0.25, 0.08, 2000); }
    if (st % 4 === 2) noiseHit(t, out, "highpass", 7500, 0.3, 0.06);
    else if (st % 2 === 1) noiseHit(t, out, "highpass", 9000, 0.1, 0.03);
    if ([0, 3, 6].includes(st % 8)) tone(t, out, "sawtooth", ROOTS[chord] * (st % 8 === 6 ? 2 : 1), 0.42, 0.26, 520);
    if (st % 2 === 0) tone(t, out, "triangle", CHORDS[chord][ARP[(st / 2) % 4]] * 2, 0.16, 0.32, 3200);
  }

  // Look-ahead scheduler: each phone plays the pattern shifted by its own offset.
  function schedule(musicNow) {
    if (!audio.on) return;
    const ctx = audio.ctx;
    const horizon = ctx.currentTime + 0.14;
    stagePhones.forEach((p, i) => {
      if (audio.next[i] == null) audio.next[i] = Math.ceil((musicNow - p.offset) / STEP);
      for (;;) {
        const s = audio.next[i];
        const at = s * STEP + p.offset - audio.base; // context time to play this step on phone i
        if (at > horizon) break;
        if (at >= ctx.currentTime - 0.005) playStep(s, Math.max(at, ctx.currentTime), audio.buses[i]);
        audio.next[i] = s + 1;
      }
    });
  }

  const hearBtn = $("#hear");
  hearBtn.addEventListener("click", async () => {
    if (!audio.ctx) initAudio();
    audio.on = !audio.on;
    hearBtn.setAttribute("aria-pressed", String(audio.on));
    $("span", hearBtn).textContent = audio.on ? "Sound on" : "Hear it sync";
    if (audio.on) {
      await audio.ctx.resume();
      const now = clock();
      audio.base = now - audio.ctx.currentTime;
      audio.next = [];
      audio.master.gain.cancelScheduledValues(audio.ctx.currentTime);
      audio.master.gain.setValueAtTime(0.9, audio.ctx.currentTime);
      startStory(now); // replay: hear the messy echo, then the snap into one beat
      if (scrollY > stage.offsetTop + stage.offsetHeight - 100) stage.scrollIntoView({ behavior: "smooth", block: "center" });
    } else {
      audio.master.gain.setTargetAtTime(0.0001, audio.ctx.currentTime, 0.05);
      setTimeout(() => !audio.on && audio.ctx.suspend(), 300);
    }
  });
  document.addEventListener("visibilitychange", () => {
    if (!audio.ctx) return;
    if (document.hidden) audio.ctx.suspend();
    else if (audio.on) { audio.ctx.resume(); audio.next = []; }
  });

  /* ---------------------------------------------------------------- the clock all visuals follow */
  const perf0 = performance.now() / 1000;
  function clock() {
    if (audio.on && audio.ctx && audio.ctx.state === "running") {
      // what is being heard right now, like the app uses the speaker's real timestamp
      const lat = audio.ctx.outputLatency || audio.ctx.baseLatency || 0;
      return audio.ctx.currentTime - lat + audio.base;
    }
    return performance.now() / 1000 - perf0;
  }

  /* ---------------------------------------------------------------- main loop */
  let last = clock();
  startStory(last);
  function frame() {
    const now = clock();
    const dt = Math.min(0.1, Math.max(0, now - last));
    last = now;
    story(now, dt);
    schedule(now);
    if (visible.has(stage)) for (const p of stagePhones) drawPhone(p, now - p.offset, !reduced);
    if (visible.has(featureHost)) drawPhone(feature, now, false);
    requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);

  /* ---------------------------------------------------------------- step 3 waveforms */
  $$(".viz-waves .wave path").forEach((path, k) => {
    let d = "";
    for (let x = -120; x <= 520; x += 4) {
      const y = 20 + Math.sin(x * 0.07) * 9 * Math.sin(x * 0.013 + 1) + Math.sin(x * 0.23) * 4 + Math.sin(x * 0.51 + k) * 1.2;
      d += (x === -120 ? "M" : "L") + x + " " + y.toFixed(2);
    }
    path.setAttribute("d", d);
  });

  /* ---------------------------------------------------------------- handover crown distance */
  function placeCrown() {
    const box = $(".handover");
    if (!box) return;
    const l = $(".a-left", box).getBoundingClientRect();
    const r = $(".a-right", box).getBoundingClientRect();
    const b = box.getBoundingClientRect();
    const crown = $(".crown", box);
    crown.style.left = l.left - b.left + l.width / 2 - 20 + "px";
    crown.style.top = l.top - b.top - 46 + "px";
    box.style.setProperty("--hw", r.left - l.left + "px");
  }
  addEventListener("resize", placeCrown);
  addEventListener("load", placeCrown);
  placeCrown();

  /* ---------------------------------------------------------------- stats count-up */
  const statIO = new IntersectionObserver((entries) => {
    for (const e of entries) {
      if (!e.isIntersecting) continue;
      statIO.unobserve(e.target);
      const el = e.target;
      const target = parseFloat(el.dataset.count);
      const dec = +(el.dataset.dec || 0);
      if (target === 0 || reduced) continue;
      const t0 = performance.now();
      const run = (t) => {
        const k = Math.min(1, (t - t0) / 1400);
        const v = target * (1 - Math.pow(1 - k, 3));
        el.textContent = v.toFixed(dec);
        if (k < 1) requestAnimationFrame(run);
      };
      requestAnimationFrame(run);
    }
  }, { threshold: 0.6 });
  $$(".stat b").forEach((b) => statIO.observe(b));

  /* ---------------------------------------------------------------- lanes: slices arrive at different times, play together */
  const cv = $("#lanes");
  const g = cv.getContext("2d");
  let cw = 0, chh = 0, dpr = 1;
  function sizeCanvas() {
    dpr = Math.min(2, devicePixelRatio || 1);
    cw = cv.clientWidth; chh = cv.clientHeight;
    cv.width = cw * dpr; cv.height = chh * dpr;
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  addEventListener("resize", sizeCanvas);
  sizeCanvas();
  vis.observe(cv);

  const LANES = [
    { name: "Aman", sub: "host", delay: () => 0 },
    { name: "Riya", sub: "guest", delay: () => 0.25 + Math.random() * 0.5 },
    { name: "Kabir", sub: "guest", delay: () => 0.5 + Math.random() * 0.9 },
  ];
  const SLICE = 0.25; // seconds per drawn slice (the real ones are 23 ms)
  const AHEAD = 3.0;
  const arrivals = new Map(); // `${lane}:${slice}` -> arrival time
  const arrive = (lane, k) => {
    const key = lane + ":" + k;
    if (!arrivals.has(key)) arrivals.set(key, k * SLICE - AHEAD + LANES[lane].delay());
    return arrivals.get(key);
  };
  const rr = (x, y, w, h, r) => { g.beginPath(); g.roundRect ? g.roundRect(x, y, w, h, r) : g.rect(x, y, w, h); };

  function drawLanes() {
    if (!visible.has(cv)) return requestAnimationFrame(drawLanes);
    const now = performance.now() / 1000 - perf0;
    const W = cw, H = chh;
    g.clearRect(0, 0, W, H);
    const left = 92, right = W - 54, nowX = left + (right - left) * 0.78;
    const pps = (nowX - left) / AHEAD;
    const top = 40, laneH = (H - top - 10) / LANES.length;

    // time axis
    g.font = "600 12px ui-sans-serif, system-ui, sans-serif";
    g.textAlign = "center";
    for (let s = 0; s <= 3; s++) {
      const x = nowX - s * pps;
      g.fillStyle = s === 0 ? "#f4f4f1" : "#6a6a66";
      g.fillText(s === 0 ? "playing now" : `in ${s} s`, x, 18);
      g.fillStyle = "#2b2b2b";
      g.fillRect(x - 0.5, 26, 1, H - 30);
    }

    const beatPh = (now % SPB) / SPB;
    LANES.forEach((lane, li) => {
      const y = top + li * laneH + 8, h = laneH - 16;
      g.fillStyle = "#0f0f0f";
      rr(left - 4, y - 4, right - left + 8, h + 8, 12); g.fill();
      g.textAlign = "left";
      g.fillStyle = "#f4f4f1"; g.font = "700 15px Bricolage, ui-sans-serif, system-ui";
      g.fillText(lane.name, 4, y + h / 2 - 2);
      g.fillStyle = "#8c8c87"; g.font = "500 12px ui-sans-serif, system-ui";
      g.fillText(lane.sub, 4, y + h / 2 + 15);

      const k0 = Math.floor((now - 1.2) / SLICE), k1 = Math.ceil((now + AHEAD) / SLICE);
      for (let k = k0; k <= k1; k++) {
        const playAt = k * SLICE;
        const x = nowX - (playAt - now) * pps;
        const w = SLICE * pps - 3;
        if (x + w < left || x > right) continue;
        const arr = arrive(li, k);
        if (now < arr) {
          // still on its way from the host: draw it as a packet in flight from the host lane
          if (li > 0) {
            const sent = playAt - AHEAD;
            if (now > sent) {
              const f = (now - sent) / (arr - sent);
              const hy = top + 8 + (laneH - 16) / 2;
              const px = x + w / 2, py = hy + (y + h / 2 - hy) * f;
              g.fillStyle = `rgba(212,255,63,${0.35 + 0.4 * f})`;
              g.beginPath(); g.arc(px, py, 3, 0, Math.PI * 2); g.fill();
            }
          }
          continue;
        }
        const age = Math.min(1, (now - arr) / 0.25);
        const played = x + w < nowX;
        g.fillStyle = played ? "rgba(212,255,63,.12)" : `rgba(212,255,63,${0.25 + 0.75 * age})`;
        const lift = (1 - age) * 8;
        rr(Math.max(left, x), y - lift, Math.min(w, right - Math.max(left, x)), h, 6); g.fill();
      }
      // speaker pulse at the end of the lane: the same instant on every lane
      const cx = right + 28, cy = y + h / 2;
      g.fillStyle = "rgba(212,255,63,.18)";
      g.beginPath(); g.arc(cx, cy, 9 + 10 * Math.exp(-beatPh * 5), 0, Math.PI * 2); g.fill();
      g.fillStyle = "#d4ff3f";
      g.beginPath(); g.arc(cx, cy, 7, 0, Math.PI * 2); g.fill();
    });

    // the "now" line
    g.fillStyle = "rgba(244,244,241,.9)";
    g.shadowColor = "rgba(212,255,63,.8)"; g.shadowBlur = 12;
    g.fillRect(nowX - 1, 28, 2, H - 32);
    g.shadowBlur = 0;

    if (arrivals.size > 600) for (const key of [...arrivals.keys()].slice(0, 300)) arrivals.delete(key);
    requestAnimationFrame(drawLanes);
  }
  requestAnimationFrame(drawLanes);
})();
