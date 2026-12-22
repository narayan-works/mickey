import React, { useEffect, useMemo, useRef, useState } from "react";

// Voice mode: the dots stretch into pills, as they do while listening. "Rhythm" slides a wave across
// them (the same wave as the listening animation), so the heights change continuously.
const voiceHeight = (rhythm: number, i: number) => 0.35 + 0.25 * (1 + Math.sin((rhythm * Math.PI) / 180 - i * 1.2));

interface P {
  barH: number;      // green bar height, separate from the voice pills
  matchBar: boolean; // green bar is as wide as a dot
  voice: boolean;
  rhythm: number;    // 0-360, where the wave is
  dots: number;      // 0-3
  dotD: number;      // dot diameter
  gap: number;       // gap between marks
  pillW: number;
  pillH: number;
  slant: number;     // horizontal lean of the slash
  mode: "color" | "template";
  pillColor: string;
  fade: number;      // 0..1, how much the older dots fade
}

const BASE: P = { barH: 24, matchBar: true, voice: false, rhythm: 140, dots: 3, dotD: 8, gap: 3, pillW: 8, pillH: 20, slant: 0, mode: "color", pillColor: "#42BD49", fade: 0.6 };

const barWidth = (p: P) => (p.matchBar ? p.dotD : p.pillW);
const barHeight = (p: P) => (p.matchBar ? p.dotD * 3 : p.barH);

function geom(p: P) {
  const w = p.dots * (p.dotD + p.gap) + barWidth(p) + p.slant;
  const H = Math.max(20, barHeight(p)); // dots stay centred when the bar is taller
  return { w, H };
}

function svgString(p: P, ink: string, scale = 1) {
  const { w, H } = geom(p);
  const parts: string[] = [];
  for (let i = 0; i < p.dots; i++) {
    const age = p.dots - 1 - i; // 0 = newest
    const op = p.mode === "template" ? 1 - age * p.fade * 0.5 : 1;
    const fill =
      p.mode === "template"
        ? ink
        : ["#FBFDFD", "#9A9EA0", "#494C54"][Math.min(age, 2)];
    const fillFinal = p.mode === "color" && ink !== "#FFFFFF" ? ["#1E2228", "#7D848E", "#B4BAC2"][Math.min(age, 2)] : fill;
    const cx = p.dotD / 2 + i * (p.dotD + p.gap);
    const tall = p.voice ? Math.max(p.dotD, p.pillH * voiceHeight(p.rhythm, i)) : p.dotD;
    parts.push(`<rect x="${cx - p.dotD / 2}" y="${(H - tall) / 2}" width="${p.dotD}" height="${tall}" rx="${p.dotD / 2}" fill="${fillFinal}"${op < 1 ? ` fill-opacity="${op.toFixed(2)}"` : ""}/>`);
  }
  const gx = p.dots * (p.dotD + p.gap);
  const cx = gx + (barWidth(p) + p.slant) / 2;
  const half = Math.max(0, barHeight(p) - barWidth(p)) / 2;
  const pc = p.mode === "template" ? ink : p.pillColor;
  parts.push(`<line x1="${cx + p.slant / 2}" y1="${H / 2 - half}" x2="${cx - p.slant / 2}" y2="${H / 2 + half}" stroke="${pc}" stroke-width="${barWidth(p)}" stroke-linecap="round"/>`);
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${w * scale}" height="${H * scale}" viewBox="0 0 ${w} ${H}" fill="none">${parts.join("")}</svg>`;
}

function Icon({ p, dark, px }: { p: P; dark: boolean; px: number }) {
  const ink = dark ? "#FFFFFF" : "#1E2228";
  const html = useMemo(() => svgString(p, ink, px / 20), [p, ink, px]);
  return <span className="ic" dangerouslySetInnerHTML={{ __html: html }} />;
}

function AppIcon({ p, dark, size }: { p: P; dark: boolean; size: number }) {
  const { w } = geom(p);
  // fit mark to ~58% of tile width, never taller than 40%
  const px = Math.min((size * 0.7 * 20) / w, size * 0.4);
  return (
    <div className={`ic-app ${dark ? "dark" : "light"}`} style={{ width: size, height: size, borderRadius: size * 0.225, ...(dark && { background: "linear-gradient(#34363a, #1b1b1c)" }) }}>
      <Icon p={p} dark={dark} px={px} />
    </div>
  );
}

function Slider({ label, v, min, max, step, on }: { label: string; v: number; min: number; max: number; step: number; on: (n: number) => void }) {
  return (
    <label className="ic-slider">
      <span>{label}</span>
      <input type="range" min={min} max={max} step={step} value={v} onChange={(e) => on(parseFloat(e.target.value))} />
      <em>{v}</em>
    </label>
  );
}

const OPTIONS: { label: string; patch: Partial<P> & { voice: boolean } }[] = [
  { label: "Dots", patch: { voice: false, dotD: BASE.dotD, gap: BASE.gap } },
  { label: "Voice", patch: { voice: true, dotD: 5, gap: 3 } },
];

export default function LogoStudio() {
  const [p, setP] = useState<P>(BASE);
  const [copied, setCopied] = useState(false);
  const [history, setHistory] = useState<P[]>([]);
  const pRef = useRef(p);
  pRef.current = p;
  const commit = (next: P) => {
    setHistory((h) => [...h.slice(-99), pRef.current]);
    setP(next);
  };
  const set = (patch: Partial<P>) => commit({ ...pRef.current, ...patch });
  const undo = () => {
    setHistory((h) => {
      if (!h.length) return h;
      setP(h[h.length - 1]);
      return h.slice(0, -1);
    });
  };
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && !e.shiftKey && e.key.toLowerCase() === "z") {
        e.preventDefault();
        undo();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const copy = async () => {
    await navigator.clipboard.writeText(svgString(p, "#FFFFFF", 10));
    setCopied(true);
    setTimeout(() => setCopied(false), 1200);
  };

  return (
    <div className="ic-studio">
      <section className="ic-block ic-edit">
        <div className="ic-canvas">
          <div className="ic-sizes">
            {/* The icon the apps ship with today, as Finder draws it. The image has a margin, hence the sizing. */}
            <div className="ic-size">
              <div style={{ width: 96, height: 96, display: "grid", placeItems: "center" }}>
                <img src="/icon-current.png" width={119} height={119} style={{ maxWidth: "none" }} alt="Current app icon" />
              </div>
              <span>Current app icon</span>
            </div>
            {OPTIONS.map((o) => (
              <button
                key={o.label}
                className="ic-size"
                style={{ background: "none", border: 0, cursor: "pointer", font: "inherit" }}
                onClick={() => set(o.patch)}
              >
                <AppIcon p={{ ...p, ...o.patch }} dark size={96} />
                <span style={{ fontWeight: p.voice === o.patch.voice ? 700 : 400 }}>{o.label}</span>
              </button>
            ))}
          </div>
          <div className="ic-stage">
            <AppIcon p={p} dark size={200} />
            <AppIcon p={p} dark={false} size={200} />
          </div>
          <div className="ic-sizes">
            {[120, 80, 60, 40].map((z) => (
              <div key={z} className="ic-size">
                <AppIcon p={p} dark size={z} />
                <span>{z}px</span>
              </div>
            ))}
          </div>
        </div>

        <div className="ic-controls">
          <h3>Edit</h3>
          <Slider label="Rhythm" v={p.rhythm} min={0} max={360} step={1} on={(n) => set(p.voice ? { rhythm: n } : { rhythm: n, voice: true, dotD: 5, gap: 3 })} />
          <Slider label="Dots" v={p.dots} min={0} max={3} step={1} on={(n) => set({ dots: n })} />
          <Slider label="Dot size / pill width" v={p.dotD} min={4} max={12} step={0.5} on={(n) => set({ dotD: n })} />
          <Slider label="Spacing" v={p.gap} min={1} max={8} step={0.5} on={(n) => set({ gap: n })} />
          <Slider label="Bar width" v={barWidth(p)} min={2} max={12} step={0.5} on={(n) => set({ pillW: n, matchBar: false })} />
          <div className="ic-row">
            <button className={`pill-btn ${p.matchBar ? "active" : ""}`} onClick={() => set({ matchBar: !p.matchBar, pillW: barWidth(p), barH: barHeight(p) })}>Bar: dot width, 3× tall</button>
          </div>
          <Slider label="Bar height" v={barHeight(p)} min={12} max={40} step={0.5} on={(n) => set({ barH: n, pillW: barWidth(p), matchBar: false })} />
          <Slider label="Voice pill height" v={p.pillH} min={8} max={20} step={0.5} on={(n) => set({ pillH: n })} />
          <Slider label="Slant" v={p.slant} min={0} max={10} step={0.5} on={(n) => set({ slant: n })} />
          <Slider label="Fade" v={p.fade} min={0} max={1} step={0.05} on={(n) => set({ fade: n })} />
          <div className="ic-row">
            <button className={`pill-btn ${p.mode === "color" ? "active" : ""}`} onClick={() => set({ mode: "color" })}>Color</button>
            <button className={`pill-btn ${p.mode === "template" ? "active" : ""}`} onClick={() => set({ mode: "template" })}>Template (one ink)</button>
          </div>
          <label className="ic-slider">
            <span>Pill color</span>
            <input type="color" value={p.pillColor} onChange={(e) => set({ pillColor: e.target.value })} />
            <em>{p.pillColor}</em>
          </label>
          <div className="ic-row">
            <button className="pill-btn" onClick={undo} disabled={!history.length}>Undo</button>
            <button className="pill-btn" onClick={() => commit(BASE)}>Reset</button>
            <button className="pill-btn primary" onClick={copy}>{copied ? "Copied" : "Copy SVG"}</button>
          </div>
        </div>
      </section>
    </div>
  );
}
