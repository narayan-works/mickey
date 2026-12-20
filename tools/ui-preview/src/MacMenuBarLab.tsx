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
    subtitle: "Phone isn't connected — still, dimmed mic.",
    badge: "offline",
  },
  {
    id: "connecting",
    title: "2. Connecting / Waiting for PIN",
    subtitle: "Searching for Pixel or awaiting 4-digit PIN — soft breathing fade.",
    badge: "pairing",
  },
  {
    id: "ready_idle",
    title: "3a. Ready (No Text Box)",
    subtitle: "Connected, no writable text box focused — crisp mic, muted gray dot.",
    badge: "no textbox",
  },
  {
    id: "ready_focused",
    title: "3b. Ready (Text Box Focused)",
    subtitle: "Connected and ready to type — crisp mic, steady #42BD49 dot.",
    badge: "ready",
  },
  {
    id: "listening",
    title: "4. Listening (Live Voice)",
    subtitle: "Actively transcribing — #42BD49 green mic reacting to your voice.",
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

function MenuIconMotionSvg({
  styleKind,
  stateId,
  voiceLevel,
  isDarkBar,
  size,
}: {
  styleKind: "rings" | "capsule" | "wave";
  stateId: MacIconStateId;
  voiceLevel: number;
  isDarkBar: boolean;
  size: number;
}) {
  const baseInk = isDarkBar ? "#FFFFFF" : "#1E2228";
  const mutedInk = isDarkBar ? "rgba(255,255,255,0.36)" : "rgba(30,34,40,0.34)";
  const lvl = stateId === "listening" ? Math.max(0.22, voiceLevel) : 0;

  const micStroke =
    stateId === "disconnected"
      ? mutedInk
      : stateId === "listening" || stateId === "finishing"
      ? "#42BD49"
      : baseInk;

  const micOpacity = stateId === "finishing" ? 0.72 : 1;

  const dotColor =
    stateId === "ready_focused" || stateId === "listening" || stateId === "finishing"
      ? "#42BD49"
      : stateId === "ready_idle"
      ? "#68707B"
      : stateId === "connecting"
      ? "#42BD49"
      : stateId === "attention"
      ? "#E09F3E"
      : null;

  const svgClass = [
    stateId === "connecting" ? "mb-anim-breathe" : "",
    stateId === "attention" ? "mb-anim-shake" : "",
    stateId === "finishing" ? "mb-anim-settle" : "",
  ]
    .filter(Boolean)
    .join(" ");

  const capsuleScale =
    styleKind === "capsule" && stateId === "listening" ? 1 + lvl * 0.22 : 1;

  const bar1 = stateId === "listening" ? 4 + lvl * 9 : stateId === "finishing" ? 5 : 4;
  const bar2 = stateId === "listening" ? 6 + Math.min(1, lvl * 1.25) * 10 : stateId === "finishing" ? 7 : 4;
  const bar3 = stateId === "listening" ? 4 + lvl * 7 : stateId === "finishing" ? 5 : 4;

  return (
    <svg
      width={styleKind === "wave" ? size * 1.45 : size}
      height={size}
      viewBox={styleKind === "wave" ? "0 0 34 24" : "0 0 24 24"}
      fill="none"
      className={svgClass}
    >
      {styleKind === "rings" && stateId === "listening" && (
        <>
          <circle
            cx="12"
            cy="12"
            r={9.4 + lvl * 1.7}
            stroke="#42BD49"
            strokeOpacity={0.28 + lvl * 0.45}
            strokeWidth="1.2"
          />
          <circle
            cx="12"
            cy="12"
            r={10.8 + lvl * 2.4}
            stroke="#42BD49"
            strokeOpacity={0.14 + lvl * 0.25}
            strokeWidth="1"
          />
        </>
      )}

      <g
        opacity={micOpacity}
        stroke={micStroke}
        strokeWidth="2.1"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <g
          style={{
            transform: `scale(${capsuleScale})`,
            transformOrigin: "12px 8.25px",
            transition: "transform 0.08s ease",
          }}
        >
          <rect x="8.5" y="3" width="7" height="10.5" rx="3.5" />
        </g>
        <path d="M5 10.5a7 7 0 0 0 14 0" />
        <line x1="12" y1="17.5" x2="12" y2="21" />
      </g>

      {styleKind !== "wave" && dotColor && !(styleKind === "rings" && stateId === "listening") && (
        <circle
          cx="18.5"
          cy="18.5"
          r="3"
          fill={dotColor}
          className={stateId === "connecting" ? "mb-dot-pulse" : ""}
        />
      )}

      {styleKind === "wave" && (
        <g
          stroke={stateId === "listening" || stateId === "finishing" ? "#42BD49" : micStroke}
          strokeOpacity={stateId === "listening" ? 0.95 : stateId === "finishing" ? 0.55 : 0.28}
          strokeWidth="2"
          strokeLinecap="round"
        >
          <line x1="23.5" y1={12 - bar1 / 2} x2="23.5" y2={12 + bar1 / 2} />
          <line x1="27.5" y1={12 - bar2 / 2} x2="27.5" y2={12 + bar2 / 2} />
          <line x1="31.5" y1={12 - bar3 / 2} x2="31.5" y2={12 + bar3 / 2} />
        </g>
      )}
    </svg>
  );
}

export default function MacMenuBarLab({ voiceLevel }: { voiceLevel: number }) {
  const [darkBar, setDarkBar] = useState(true);
  const [stateId, setStateId] = useState<MacIconStateId>("listening");
  const [selectedStyle, setSelectedStyle] = useState<"rings" | "capsule" | "wave">("rings");

  const activeState = ICON_STATES.find((s) => s.id === stateId)!;

  return (
    <div className="mb-lab">
      <div className="mb-left">
        <div className="mb-card">
          <div className="mb-card-head">
            <div>
              <h2>Menu Bar Icon States</h2>
              <p>Click any state to preview how the mic icon animates.</p>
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
              <p>Use <strong>Use Mac Mic Breathing</strong> above to test live voice motion.</p>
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
              {(["rings", "capsule", "wave"] as const).map((kind) => (
                <button
                  key={kind}
                  className={`mb-tray-btn ${selectedStyle === kind ? "selected" : ""}`}
                  onClick={() => setSelectedStyle(kind)}
                >
                  <MenuIconMotionSvg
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
                { id: "rings", name: "1 · Breathing Rings", sub: "Concentric #42BD49 rings pulse with voice" },
                { id: "capsule", name: "2 · Capsule Bounce", sub: "Inner mic capsule scales with voice" },
                { id: "wave", name: "3 · Mini 3-Bar Wave", sub: "3 tiny bars beside the outlined mic" },
              ] as const
            ).map((v) => (
              <button
                key={v.id}
                className={`mb-zoom-card ${darkBar ? "dark" : "light"} ${selectedStyle === v.id ? "selected" : ""}`}
                onClick={() => setSelectedStyle(v.id)}
              >
                <div className="mb-zoom-icon">
                  <MenuIconMotionSvg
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
