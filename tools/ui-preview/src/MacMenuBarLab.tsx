import React, { useState } from "react";

export type MacIconStateId =
  | "disconnected"
  | "connecting"
  | "ready_idle"
  | "ready_focused"
  | "listening"
  | "finishing"
  | "attention";

interface StateSpec {
  id: MacIconStateId;
  title: string;
  subtitle: string;
  badge: string;
}

const ICON_STATES: StateSpec[] = [
  {
    id: "disconnected",
    title: "1. Disconnected",
    subtitle: "Phone isn't connected — still, dimmed logo.",
    badge: "offline",
  },
  {
    id: "connecting",
    title: "2. Connecting / Waiting for PIN",
    subtitle: "Searching for Pixel or awaiting 4-digit PIN — dots seek left to right.",
    badge: "pairing",
  },
  {
    id: "ready_idle",
    title: "3a. Ready (No Text Box)",
    subtitle: "Connected, no writable text box focused — muted gray caret.",
    badge: "no textbox",
  },
  {
    id: "ready_focused",
    title: "3b. Ready (Text Box Focused)",
    subtitle: "Connected and ready to type — blinking #42BD49 caret.",
    badge: "ready",
  },
  {
    id: "listening",
    title: "4. Listening (Live Voice)",
    subtitle: "Actively transcribing — green caret and dots reacting to your voice.",
    badge: "listening",
  },
  {
    id: "finishing",
    title: "5. Finishing / Refining",
    subtitle: "You just stopped; final words settling (~0.3s) back to idle.",
    badge: "settling",
  },
  {
    id: "attention",
    title: "6. Needs Attention",
    subtitle: "Missing Accessibility permission or connection dropped — subtle shake.",
    badge: "blocked",
  },
];

type LogoStyle = "pill" | "trail" | "both";

/* PixMickey logo: three fading dots (word-recency trail) + green caret pill.
   viewBox 40x20 — dots r4 at x=4,16,28; pill 4 wide at x=36. */
function LogoIcon({
  styleKind,
  stateId,
  voiceLevel,
  isDarkBar,
  size,
}: {
  styleKind: LogoStyle;
  stateId: MacIconStateId;
  voiceLevel: number;
  isDarkBar: boolean;
  size: number;
}) {
  const dots = isDarkBar
    ? ["#747C87", "#BFBFBF", "#FFFFFF"]
    : ["#B4BAC2", "#7D848E", "#1E2228"];
  const muted = isDarkBar ? "rgba(255,255,255,0.28)" : "rgba(30,34,40,0.28)";
  const GREEN = "#42BD49";

  const lvl = stateId === "listening" ? Math.max(0.22, voiceLevel) : 0;

  const pillColor =
    stateId === "disconnected"
      ? muted
      : stateId === "connecting"
      ? GREEN
      : stateId === "ready_idle"
      ? "#68707B"
      : stateId === "attention"
      ? "#E09F3E"
      : GREEN;

  const dotFill = (i: number) => (stateId === "disconnected" ? muted : dots[i]);

  // pill height: rests short-ish at 14, grows with voice in pill/both styles
  const reactsPill = styleKind !== "trail";
  let pillH = 14;
  if (stateId === "listening") pillH = reactsPill ? 8 + lvl * 12 : 16;
  if (stateId === "finishing") pillH = 16;
  if (stateId === "disconnected") pillH = 10;
  pillH = Math.min(20, Math.max(6, pillH));

  const reactsDots = styleKind !== "pill";
  const dotClass = (i: number) => {
    if (stateId === "connecting") return "mb-dot mb-dot-seek";
    if (stateId === "listening" && reactsDots) return "mb-dot mb-dot-bob";
    return "mb-dot";
  };
  const dotStyle = (i: number): React.CSSProperties => ({
    animationDelay: `${i * 0.12}s`,
    ...(stateId === "listening" ? ({ "--amp": (1 + lvl * 0.45).toFixed(2) } as React.CSSProperties) : {}),
  });

  const svgClass = [
    stateId === "attention" ? "mb-anim-shake" : "",
    stateId === "finishing" ? "mb-anim-settle" : "",
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <svg width={size * 2} height={size} viewBox="0 0 40 20" fill="none" className={svgClass}>
      {[4, 16, 28].map((cx, i) => (
        <circle
          key={cx}
          cx={cx}
          cy="10"
          r="4"
          fill={dotFill(i)}
          className={dotClass(i)}
          style={dotStyle(i)}
          opacity={stateId === "finishing" ? 0.85 : 1}
        />
      ))}
      <rect
        className={`mb-pill ${stateId === "ready_focused" ? "mb-caret-blink" : ""} ${stateId === "connecting" ? "mb-anim-breathe" : ""}`}
        x="36"
        y={10 - pillH / 2}
        width="4"
        height={pillH}
        rx="2"
        fill={pillColor}
      />
    </svg>
  );
}

export default function MacMenuBarLab({ voiceLevel }: { voiceLevel: number }) {
  const [darkBar, setDarkBar] = useState(true);
  const [stateId, setStateId] = useState<MacIconStateId>("listening");
  const [selectedStyle, setSelectedStyle] = useState<LogoStyle>("both");

  const activeState = ICON_STATES.find((s) => s.id === stateId)!;

  return (
    <div className="mb-lab">
      <div className="mb-left">
        <div className="mb-card">
          <div className="mb-card-head">
            <div>
              <h2>Menu Bar Icon States</h2>
              <p>Click any state to preview how the logo animates.</p>
            </div>
            <button className="pill-btn" onClick={() => setDarkBar((d) => !d)}>
              {darkBar ? "Dark Bar" : "Light Bar"}
            </button>
          </div>

          <div className="mb-state-list">
            {ICON_STATES.map((s) => (
              <button
                key={s.id}
                className={`mb-state-row ${stateId === s.id ? "active" : ""}`}
                onClick={() => setStateId(s.id)}
              >
                <span className="mb-state-title">{s.title}</span>
                <span className="mb-state-badge">{s.badge}</span>
              </button>
            ))}
          </div>

          <div className="mb-active-detail">
            <strong>{activeState.title}</strong>
            <span>{activeState.subtitle}</span>
          </div>
        </div>
      </div>

      <div className="mb-right">
        <div className="mb-card">
          <div className="mb-card-head">
            <div>
              <h2>Live Menu Bar (1×) &amp; Motion Styles (4×)</h2>
              <p>Use <strong>Live mic</strong> above to test live voice motion.</p>
            </div>
          </div>

          <div className={`mb-strip ${darkBar ? "dark" : "light"}`}>
            <div className="mb-strip-left">
              <span></span>
              <strong>Antigravity</strong>
              <span>File</span>
              <span>Edit</span>
            </div>
            <div className="mb-strip-right">
              {(["pill", "trail", "both"] as const).map((kind) => (
                <button
                  key={kind}
                  className={`mb-tray-btn ${selectedStyle === kind ? "selected" : ""}`}
                  onClick={() => setSelectedStyle(kind)}
                >
                  <LogoIcon
                    styleKind={kind}
                    stateId={stateId}
                    voiceLevel={voiceLevel}
                    isDarkBar={darkBar}
                    size={17}
                  />
                </button>
              ))}
              <span className="mb-clock">Sun 1:52 AM</span>
            </div>
          </div>

          <div className="mb-zoom-grid">
            {(
              [
                { id: "pill", name: "1 · Pulsing Caret", sub: "Green pill grows and shrinks with voice" },
                { id: "trail", name: "2 · Trail Ripple", sub: "Dots swell in sequence, caret holds" },
                { id: "both", name: "3 · Both", sub: "Caret reacts and dots ripple" },
              ] as const
            ).map((v) => (
              <button
                key={v.id}
                className={`mb-zoom-card ${darkBar ? "dark" : "light"} ${selectedStyle === v.id ? "selected" : ""}`}
                onClick={() => setSelectedStyle(v.id)}
              >
                <div className="mb-zoom-icon">
                  <LogoIcon
                    styleKind={v.id}
                    stateId={stateId}
                    voiceLevel={voiceLevel}
                    isDarkBar={darkBar}
                    size={38}
                  />
                </div>
                <div className="mb-zoom-meta">
                  <strong>{v.name}</strong>
                  <span>{v.sub}</span>
                </div>
              </button>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
