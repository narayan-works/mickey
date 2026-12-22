import React, { useEffect, useRef, useState } from "react";

/* One set of shapes. Every state is just a target vector; springs glide
   the current vector toward it, so any state morphs into any other.
   viewBox 36x20: dots r4 + bar (the logo) · or capsule+arc+stem (the mic). */

type Rgb = [number, number, number];
const SLATE: Rgb = [90, 98, 112], GRAY: Rgb = [191, 191, 191], WHITE: Rgb = [255, 255, 255];
const GREEN: Rgb = [66, 189, 73], AMBER: Rgb = [224, 159, 62], IDLE: Rgb = [104, 112, 123], DIM: Rgb = [110, 116, 126];

interface V {
  dx: number[]; dr: number[]; dop: number[]; dc: Rgb[];
  bx: number; by: number; bw: number; bh: number; bop: number; bc: Rgb;
  arc: number; stem: number; dy: number[]; ring: number; theta: number; done: number; dst: number[];
}

const logo = (o: Partial<V> = {}): V => ({
  dx: [4, 14.5, 25], dr: [4, 4, 4], dop: [1, 1, 1], dc: [SLATE, GRAY, WHITE],
  bx: 32.75, by: 10, bw: 2.5, bh: 20, bop: 1, bc: GREEN, arc: 0, stem: 0, dy: [0, 0, 0], ring: 0, theta: 0, done: 0, dst: [0, 0, 0], ...o,
});

export type StateId = "disconnected" | "connecting" | "ready_idle" | "ready_focused" | "listening" | "finishing" | "attention";

const STATES: { id: StateId; label: string; note: string; v: V }[] = [
  { id: "disconnected", label: "Disconnected", note: "The icon is faded and doesn’t move.",
    v: logo({ dop: [0.3, 0.3, 0.3], dc: [DIM, DIM, DIM], bop: 0.3, bh: 10, bc: DIM }) },
  { id: "connecting", label: "Connecting", note: "The dots hop while it looks for your phone.",
    v: logo({ bh: 14 }) },
  { id: "ready_idle", label: "Ready · no textbox", note: "Connected, but you aren’t in a text box. The cursor is grey.",
    v: logo({ bc: IDLE }) },
  { id: "ready_focused", label: "Ready · textbox", note: "You’re in a text box. The green cursor blinks.",
    v: logo() },
  { id: "listening", label: "Listening", note: "The dots move with your voice while you talk.",
    v: logo() },
  { id: "finishing", label: "Finishing", note: "It’s cleaning up the text. Press “Text pasted” to see the tick.",
    v: logo({ dx: [32.75, 32.75, 32.75], dr: [0, 0, 0], bw: 2.6, bop: 1, ring: 1, theta: 1, done: 1 }) },
  { id: "attention", label: "Needs attention", note: "Something needs fixing, like a permission. The cursor turns amber.",
    v: logo({ bc: AMBER, dop: [0.55, 0.55, 0.55] }) },
];

// flatten to numbers so one spring loop handles everything
const flat = (v: V): number[] => [
  ...v.dx, ...v.dr, ...v.dop, ...v.dc.flat(), v.bx, v.by, v.bw, v.bh, v.bop, ...v.bc, v.arc, v.stem, ...v.dy, v.ring, v.theta, v.done, ...v.dst,
];
const unflat = (a: number[]): V => ({
  dx: a.slice(0, 3), dr: a.slice(3, 6), dop: a.slice(6, 9),
  dc: [a.slice(9, 12) as Rgb, a.slice(12, 15) as Rgb, a.slice(15, 18) as Rgb],
  bx: a[18], by: a[19], bw: a[20], bh: a[21], bop: a[22], bc: a.slice(23, 26) as Rgb, arc: a[26], stem: a[27], dy: a.slice(28, 31), ring: a[31], theta: a[32], done: a[33], dst: a.slice(34, 37),
});
const rgb = (c: number[]) => `rgb(${c.map((n) => Math.max(0, Math.min(255, Math.round(n)))).join(",")})`;

// Ring + tick geometry, relative to the donut's center. The loader arc is a "snake" of length
// SF that runs counter-clockwise round the ring; the ring path ends where the tick begins,
// so the snake carries on into the tick and finally lies exactly along it.
const RF = 5.7;
const TICK_A: [number, number] = [RF * Math.cos(Math.PI - 0.1), RF * Math.sin(Math.PI - 0.1)];
const TICK_B: [number, number] = [TICK_A[0] + 3.4, TICK_A[1] + 3.4];
const TICK_C: [number, number] = [TICK_B[0] + 6.8, TICK_B[1] - 6.8];
const L1 = Math.hypot(TICK_B[0] - TICK_A[0], TICK_B[1] - TICK_A[1]);
const L2 = Math.hypot(TICK_C[0] - TICK_B[0], TICK_C[1] - TICK_B[1]);
const SF = L1 + L2;                 // snake length == tick length
const A0 = 3 * Math.PI - 0.1;       // ring angle at path start; angle(s) = A0 - s/RF
const RING_LEN = 2 * Math.PI * RF;
function pathPoint(sp: number): [number, number] {
  if (sp <= RING_LEN) { const a = A0 - sp / RF; return [RF * Math.cos(a), RF * Math.sin(a)]; }
  const m = Math.min(SF, sp - RING_LEN);
  return m <= L1
    ? [TICK_A[0] + (TICK_B[0] - TICK_A[0]) * (m / L1), TICK_A[1] + (TICK_B[1] - TICK_A[1]) * (m / L1)]
    : [TICK_B[0] + (TICK_C[0] - TICK_B[0]) * ((m - L1) / L2), TICK_B[1] + (TICK_C[1] - TICK_B[1]) * ((m - L1) / L2)];
}

// cropW: visible width of the 36x20 canvas. The content (dots + bar) really spans x 0..34, so indicators crop to 34.
function Mark({ v, shake, height, spin, uid, snake, cropW = 36 }: { v: V; shake: number; height: number; spin: number; uid: string; snake: number | null; cropW?: number }) {
  const w = Math.max(0.01, v.bw), h = Math.max(0.01, v.bh);
  // The bar is one stroked line. Every point is placed relative to the donut's center C
  // (the line is a tangent to the donut at the blinker's spot). bend (0..1) moves each point,
  // in polar terms, from its spot on the line to its spot on the ring: the angle wraps around
  // C and the radius settles to the ring radius. So it stays one smooth curve that lands
  // exactly on the donut, and spin simply adds to the angle.
  const N = 32;
  const bend = Math.max(0, Math.min(1, v.theta));
  const psi = -(spin * Math.PI) / 180 * bend;
  const S0 = Math.max(0.01, h - w);
  // the donut (and later the tick) slides to the middle of the logo as the line bends into it
  const cxC = (v.bx - RF) + (17 - (v.bx - RF)) * bend;
  const pts: string[] = [];
  const angs: number[] = [], rads: number[] = [];
  for (let k = 0; k <= N; k++) {
    const u = k / N - 0.5;
    const sL = u * S0, sR = u * SF;
    const aL = Math.atan2(sL, RF), rL = Math.hypot(RF, sL);
    const aR = sR / RF, rR = RF;
    const ang = aL + (aR - aL) * bend + psi, rad = rL + (rR - rL) * bend;
    angs.push(ang); rads.push(rad);
    pts.push(`${(cxC + rad * Math.cos(ang)).toFixed(3)} ${(v.by + rad * Math.sin(ang)).toFixed(3)}`);
  }
  // after loading, the loader arc keeps running round the ring and carries on into the tick
  const done = Math.max(0, Math.min(1, v.done));
  if (snake !== null) {
    for (let k = 0; k <= N; k++) {
      const [px, py] = pathPoint(snake - (k / N) * SF);
      pts[k] = `${(cxC + px).toFixed(3)} ${(v.by + py).toFixed(3)}`;
    }
  }
  const d = `M ${pts.join(" L ")}`;
  const rot = "";
  const barShape = (
    <path d={d} transform={rot} stroke={rgb(v.bc)} strokeWidth={w} strokeLinecap="round" strokeLinejoin="round" opacity={Math.max(0, Math.min(1, v.bop))} />
  );
  return (
    <svg width={(height * cropW) / 20} height={height} viewBox={`0 0 ${cropW} 20`} fill="none" style={{ overflow: "visible" }}>
      <g transform={`translate(${shake} 0)`}>
        <circle cx={cxC} cy="10" r="5.7" stroke="rgb(66,189,73)" strokeOpacity={0.22 * Math.max(0, Math.min(1, v.ring)) * (1 - Math.max(0, Math.min(1, v.done)))} strokeWidth="2.6" />
        {[0, 1, 2].map((i) => (
          <rect key={i} x={v.dx[i] - Math.max(0, v.dr[i])} y={10 + v.dy[i] - Math.max(0, v.dr[i]) - v.dst[i] / 2} width={Math.max(0, v.dr[i]) * 2} height={Math.max(0, v.dr[i]) * 2 + Math.max(0, v.dst[i])} rx={Math.max(0, v.dr[i])} fill={rgb(v.dc[i])} opacity={Math.max(0, Math.min(1, v.dop[i]))} />
        ))}
        {barShape}

      </g>
    </svg>
  );
}

const POP: Record<StateId, { status: string; tone: string; device: string; pin?: boolean; action?: string }> = {
  disconnected: { status: "Not connected", tone: "off", device: "Not found" },
  connecting: { status: "Waiting for your Pixel", tone: "wait", device: "Pairing…", pin: true },
  ready_idle: { status: "Connected · no text box", tone: "idle", device: "Connected" },
  ready_focused: { status: "Ready to type", tone: "on", device: "Connected" },
  listening: { status: "Listening…", tone: "on", device: "Connected" },
  finishing: { status: "Finishing up…", tone: "on", device: "Connected" },
  attention: { status: "Needs Accessibility access", tone: "warn", device: "Connected", action: "Open System Settings" },
};

const LOGS: Record<StateId, [string, string, string][]> = {
  disconnected: [["", "INFO", "Browsing _pixmickey._tcp"], ["", "INFO", "No devices advertising yet"]],
  connecting: [["", "INFO", "Pixel found: Pixel 9"], ["to", "-> Pixel", "hello"], ["", "INFO", "Waiting for PIN"]],
  ready_idle: [["from", "<- Pixel", "paired"], ["", "INFO", "Focus: no textbox"]],
  ready_focused: [["from", "<- Pixel", "paired"], ["", "INFO", "Focus: textbox (antigravity)"]],
  listening: [["to", "-> Pixel", "state: listening"], ["from", "<- Pixel", "partial: “hello how are”"], ["paste", "PASTE", "typed 14 chars"]],
  finishing: [["from", "<- Pixel", "final: “Hello, how are you?”"], ["to", "-> Pixel", "state: polishing"], ["paste", "PASTE", "replaced 14 chars"]],
  attention: [["err", "ERR", "Accessibility permission missing"], ["err", "ERR", "Cannot paste into focused app"]],
};

// Final spec: pill, 8px above/below the icon, 16px at the sides.
const IND_STYLES: { id: string; label: string; note: string; radius: "full" | number; h: number }[] = [
  { id: "pill", label: "Pill", note: "8px top/bottom · 16px sides", radius: "full", h: 22 },
];
const IND_PADS = [{ id: "final", label: "8 / 16", y: 8, x: 16 }];

export default function MotionLab({ voiceLevel }: { voiceLevel: number }) {
  const [stateId, setStateId] = useState<StateId>("ready_focused");
  const [playAll, setPlayAll] = useState(false);
  const [popOpen, setPopOpen] = useState(true);
  const [inspOpen, setInspOpen] = useState(false);
  const [speed, setSpeed] = useState(14);
  const [bounce, setBounce] = useState(0.35);
  const [indDark, setIndDark] = useState(true);
  const [indGuides, setIndGuides] = useState(false);
  const [frame, setFrame] = useState<{ v: V; shake: number; spin: number; snake: number | null }>({ v: STATES[4].v, shake: 0, spin: 0, snake: null });

  const cur = useRef(flat(STATES[4].v));
  const vel = useRef(new Array(37).fill(0));
  const stateRef = useRef(stateId);
  const enter = useRef(0);
  const voiceRef = useRef(voiceLevel);
  const params = useRef({ speed, bounce });
  stateRef.current = stateId;
  voiceRef.current = voiceLevel;
  params.current = { speed, bounce };

  const pasted = useRef<number | null>(null);   // time the text was pasted (null = still processing)
  useEffect(() => {
    enter.current = performance.now() / 1000;
    pasted.current = null;
    if (stateId === "finishing" && playAll) {     // demo loop: pretend the paste lands after 1.2s
      const id = window.setTimeout(() => { pasted.current = performance.now() / 1000; }, 1200);
      return () => window.clearTimeout(id);
    }
  }, [stateId, playAll]);

  useEffect(() => {
    if (!playAll) return;
    const order = STATES.map((s) => s.id);
    const id = window.setInterval(() => {
      setStateId((s) => order[(order.indexOf(s) + 1) % order.length]);
    }, 3000);
    return () => window.clearInterval(id);
  }, [playAll]);

  useEffect(() => {
    let raf = 0, last = performance.now();
    const tick = (nowMs: number) => {
      const dt = Math.min(0.033, (nowMs - last) / 1000);
      last = nowMs;
      const t = nowMs / 1000;
      const id = stateRef.current;
      const target = flat(STATES.find((s) => s.id === id)!.v);
      let since = t - enter.current;

      // live loops layered on the target
      const lvl = voiceRef.current > 0.03 ? voiceRef.current : 0.5 + 0.5 * Math.sin(t * 3.1) * Math.sin(t * 1.3 + 1);
      if (id === "listening") {
        // dots become pills that wave with the voice, like a level meter
        for (let i = 0; i < 3; i++) {
          const wave = 0.5 + 0.5 * Math.sin(t * 8 - i * 1.2);
          target[34 + i] = 1 + Math.min(1, lvl) * (4 + 10 * wave);
        }
      }
      if (id === "connecting") {
        for (let i = 0; i < 3; i++) target[6 + i] = 0.25 + 0.75 * (0.5 + 0.5 * Math.sin(t * 4 - i * 0.9));
        for (let i = 0; i < 3; i++) target[28 + i] = -Math.abs(Math.sin(t * 3.6 - i * 0.9)) * 3;
      }
      if (id === "ready_focused" || id === "connecting" || id === "listening") {
        // real caret blink: on 0.53s, off 0.53s, with a very short fade at each edge
        const ph = (t % 1.06) / 1.06, e = 0.06;
        target[22] = ph < e ? ph / e : ph < 0.5 ? 1 : ph < 0.5 + e ? 1 - (ph - 0.5) / e : 0;
      }

      const { speed: sp, bounce: bn } = params.current;
      const k = sp * sp, zeta = 1 - bn * 0.7, c = 2 * Math.sqrt(k) * zeta;
      const x = cur.current, v = vel.current;
      for (let n = 0; n < 2; n++) {
        const h = dt / 2;
        for (let i = 0; i < x.length; i++) {
          v[i] += (k * (target[i] - x[i]) - c * v[i]) * h;
          x[i] += v[i] * h;
        }
      }
      const shake = id === "attention" ? 1.2 * Math.sin((since % 2.6) * 38) * Math.exp(-(since % 2.6) * 3) : 0;
      // blink must stay crisp, so it skips the spring
      if (id === "ready_focused" || id === "connecting" || id === "listening") { x[22] = target[22]; v[22] = 0; }
      // Finishing is timed (no spring): the dots backspace INTO the bar, rightmost first,
      // while the bar bends into the donut. All of it ends together, then it just spins.
      const T = 0.7;
      const ease = (z: number) => { const c = Math.max(0, Math.min(1, z)); return c < 0.5 ? 4 * c * c * c : 1 - Math.pow(-2 * c + 2, 3) / 2; };
      let spin = 0;
      let snake: number | null = null;
      if (id === "finishing") {
        // The pill shrinks to a circle over MORPH seconds. The dots merge and the ring forms inside that window
        // (so nothing pokes out of the shrinking shape); the spinning loader starts once the circle is done.
        const MORPH = 0.6;
        const raw = since;
        since = raw < MORPH ? (raw / MORPH) * T : T + (raw - MORPH);
        const L = flat(logo());
        const p = ease(since / T);
        for (let i = 0; i < 3; i++) {
          const d = ease((since - (2 - i) * 0.1) / 0.35);
          x[i] = L[i] + (32.75 - L[i]) * d;
          x[3 + i] = 4 * (1 - d * d);
          x[6 + i] = 1;
          v[i] = v[3 + i] = v[6 + i] = 0;
        }
        x[20] = 2.5 + (2.6 - 2.5) * p;
        x[31] = p;
        x[32] = p;
        const spinU = (z: number) => (z < T ? (420 * z * z) / (2 * T) : 420 * (z - T / 2)) * (Math.PI / 180);
        const sinceD = pasted.current !== null ? T + Math.max(0, pasted.current - enter.current - MORPH) : Infinity;   // loads until the text is pasted
        const th0 = SF / RF;
        const sD = Number.isFinite(sinceD) ? RF * (A0 + th0 / 2) + RF * spinU(sinceD) : 0;     // head position (unwrapped) when the tick starts
        const n = Math.floor(sD / RING_LEN);
        const sEnd = (n + 1) * RING_LEN + SF;                    // head at the tick's tip
        if (Number.isFinite(sinceD) && since > sinceD) {
          const sHead = Math.min(sEnd, sD + RF * (420 * Math.PI / 180) * (since - sinceD));
          snake = sHead - n * RING_LEN;
          x[33] = Math.max(0, Math.min(1, (sHead - sD) / (sEnd - sD)));
        } else x[33] = 0;
        for (const i of [20, 31, 32, 33]) v[i] = 0;
        // matches the Mac: angle/speed continuous at the junction (147deg, 420deg/s)
        // spin during the morph: angle(u) = a u^2 + b u, chosen so angle (147deg) and speed (420deg/s) meet the loader's at the end
        const sa = 420 * MORPH - 147, sb = 294 - 420 * MORPH, su = raw / MORPH;
        spin = raw < MORPH ? sa * su * su + sb * su : 420 * (since - T / 2);
        spin %= 360;
      }
      setFrame({ v: unflat([...x]), shake, spin, snake });
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, []);

  const active = STATES.find((s) => s.id === stateId)!;

  return (
    <div className="mo-lab">
      <div className="mo-stage"><Mark uid="big" v={frame.v} shake={frame.shake} spin={frame.spin} snake={frame.snake} height={140} /></div>

      <div className="mo-bar">
        <div className="mo-bar-left"><span></span><strong>Mickey</strong><span>File</span><span>Edit</span></div>
        <div className="mo-bar-right">
          <button className={`mo-icon ${popOpen ? "open" : ""}`} onClick={() => setPopOpen((o) => !o)} aria-label="Mickey menu"><Mark uid="bar" v={frame.v} shake={frame.shake} spin={frame.spin} snake={frame.snake} height={16} /></button>
          <span className="mo-clock">Sun 1:52 AM</span>
        </div>
        {popOpen && (
          <div className="mo-pop">
            <div className="mo-pop-row dim"><span>{POP[stateId].status}</span></div>
            <div className="mo-pop-row link"><span>Pairing PIN: 4827</span></div>
            {POP[stateId].action && <div className="mo-pop-row warn"><span>⚠️ Grant Accessibility Permission…</span></div>}
            <div className="mo-pop-rule" />
            <div className="mo-pop-row link"><span><i>✓</i>Push-to-Talk</span></div>
            <div className="mo-pop-row link"><span><i></i>Tap-to-Toggle</span></div>
            <div className="mo-pop-row link"><span>Shortcut: ⌥ + m</span></div>
            <div className="mo-pop-rule" />
            <button className="mo-pop-row link" onClick={() => { setPopOpen(false); setInspOpen(true); }}><span>Open Debug Inspector…</span><kbd>⌘ D</kbd></button>
            <div className="mo-pop-row link"><span>Quit Mickey</span><kbd>⌘ Q</kbd></div>
          </div>
        )}
      </div>

      {inspOpen && (
        <div className="mo-insp">
          <div className="mo-insp-title">
            <span>Mickey Debug Inspector</span>
            <button onClick={() => setInspOpen(false)} aria-label="Close">×</button>
          </div>
          <div className="mo-insp-head">
            <div>
              <h4>Mickey Debug Inspector</h4>
              <code>{POP[stateId].status} · {stateId === "listening" ? "latency 142 ms" : "latency —"}</code>
            </div>
            <code className={stateId === "attention" ? "warn" : ""}>● {stateId === "attention" ? "ACCESSIBILITY NEEDED" : "ACCESSIBILITY OK"}</code>
          </div>
          <div className="mo-insp-box">
            <span className="field">Pixel IP or 127.0.0.1</span>
            <button className="pill-btn">Connect IP</button>
            <button className="pill-btn primary">USB (127.0.0.1)</button>
            <button className="pill-btn">Disconnect</button>
          </div>
          <div className="mo-insp-box">
            <span>Mode: Live + Fix</span><span>Trigger: Push-to-Talk</span><span>Nano Polish ☑</span>
            <span className="grow" />
            <button className="pill-btn primary">Test Start</button>
            <button className="pill-btn">Test Stop</button>
          </div>
          <div className="mo-insp-label"><span>PROTOCOL &amp; EVENT LOG</span><button className="pill-btn">Clear</button></div>
          <div className="mo-insp-log">
            {LOGS[stateId].map((l, i) => (
              <div key={i}><em>01:52:{String(10 + i * 3).padStart(2, "0")}.{i}4</em><b className={l[0]}>{l[1]}</b><span>{l[2]}</span></div>
            ))}
          </div>
        </div>
      )}
      <p className="mo-note"><strong>{active.label}</strong> — {active.note}</p>

      <div className="mo-states">
        {STATES.map((s) => (
          <button key={s.id} className={`pill-btn ${stateId === s.id ? "active" : ""}`} onClick={() => { setPlayAll(false); setStateId(s.id); }}>
            {s.label}
          </button>
        ))}
        {stateId === "finishing" && (
          <button className="pill-btn primary" onClick={() => { if (pasted.current === null) pasted.current = performance.now() / 1000; }}>
            Text pasted
          </button>
        )}
        <button className={`pill-btn ${playAll ? "primary" : ""}`} onClick={() => setPlayAll((p) => !p)}>
          {playAll ? "Stop" : "Play all"}
        </button>
      </div>

      <div className="mo-ind">
        <div className="mo-ind-head">
          <h4>Dictation indicator · pill</h4>
          <span className="grow" />
          <button className={`pill-btn ${indGuides ? "primary" : ""}`} onClick={() => setIndGuides((g) => !g)}>Padding guides</button>
          <button className="pill-btn" onClick={() => setIndDark((d) => !d)}>{indDark ? "Dark desktop" : "Light desktop"}</button>
        </div>
        <p className="mo-ind-note">Plays whichever state is selected above — pick <strong>Listening</strong> or <strong>Finishing</strong>. 8px above and below the icon, 16px at the sides, measured from the icon&apos;s own edges.</p>
        <div className={`mo-ind-grid ${indDark ? "dark" : "light"}`}>
          {IND_STYLES.map((st) => (
            <div className="mo-ind-row" key={st.id}>
              <div className="mo-ind-label"><strong>{st.label}</strong><span>{st.note}</span></div>
              {IND_PADS.map((pd) => (
                <div className="mo-ind-cell" key={pd.id}>
                  <div
                    className={`mo-ind-shape ${indDark ? "dark" : "light"}`}
                    style={{
                      // pill 69.4 x 38; while finishing it shrinks to a 38 x 38 circle around the loader/tick
                      width: stateId === "finishing" ? st.h + pd.y * 2 : st.h * 1.7 + pd.x * 2,
                      height: st.h + pd.y * 2,
                      padding: `${pd.y}px 0`,
                      boxSizing: "border-box",
                      justifyContent: "center",
                      borderRadius: 999,
                    }}
                  >
                    <div className={`mo-ind-icon ${indGuides ? "guides" : ""}`} style={{ width: st.h * 1.7, height: st.h }}>
                      <Mark uid={`ind-${st.id}-${pd.id}`} v={frame.v} shake={frame.shake} spin={frame.spin} snake={frame.snake} height={st.h} cropW={34} />
                    </div>
                  </div>
                  <small>{pd.label} px</small>
                </div>
              ))}
            </div>
          ))}
        </div>
      </div>

      <div className="mo-tune">
        <label className="ic-slider"><span>Speed</span>
          <input type="range" min={6} max={30} step={1} value={speed} onChange={(e) => setSpeed(+e.target.value)} /><em>{speed}</em></label>
        <label className="ic-slider"><span>Bounce</span>
          <input type="range" min={0} max={1} step={0.05} value={bounce} onChange={(e) => setBounce(+e.target.value)} /><em>{bounce}</em></label>
      </div>
    </div>
  );
}
