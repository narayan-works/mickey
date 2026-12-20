import React, { useEffect, useRef, useState } from "react";
import "./App.css";
import MacMenuBarLab from "./MacMenuBarLab";

interface SimStage {
  text: string;
  raw?: number;
  refinedIndices?: number[];
}

const SIM_STAGES: SimStage[] = [
  { text: "okay this is me", raw: 4 },
  { text: "okay this is me testing out", raw: 3 },
  { text: "okay this is me testing out the live", raw: 2 },
  { text: "Okay, this is me testing out the live", refinedIndices: [0] },
  { text: "Okay, this is me testing out the live transcription on my pixel", raw: 3 },
  { text: "Okay, this is me testing out the live transcription on my pixel right now", raw: 3 },
  { text: "Okay, this is me testing out the live transcription on my Pixel right now.", refinedIndices: [11, 13] },
  { text: "Okay, this is me testing out the live transcription on my Pixel right now. as i keep talking", raw: 4 },
  { text: "Okay, this is me testing out the live transcription on my Pixel right now. as i keep talking older lines scroll", raw: 3 },
  { text: "Okay, this is me testing out the live transcription on my Pixel right now. As I keep talking, older lines scroll up.", refinedIndices: [14, 15, 17, 21] },
];

const INITIAL_TEXT = "Okay, this is me testing out the live transcription on my Pixel right now.";
const GIBBERISH_POOL = ["smooth", "airy", "listening", "live", "words", "flowing", "pixel", "voice", "typing", "right", "now", "clean", "signal"];

interface PhoneVariant {
  id: string;
  className: string;
  title: string;
  subtitle: string;
  auraColor: "blue" | "green";
}

const VARIANTS: PhoneVariant[] = [
  {
    id: "phone1",
    className: "phone",
    title: "Option 1 — Blue Aura + Red Mic",
    subtitle: "#364CE4 line, text & aura · Red record button & rings",
    auraColor: "blue",
  },
  {
    id: "phone2",
    className: "phone phone-green",
    title: "Option 2 — Dark + All Green (#42BD49)",
    subtitle: "#1E2228 dark canvas · #42BD49 line, text, aura, button & rings",
    auraColor: "green",
  },
  {
    id: "phone3",
    className: "phone phone-blue",
    title: "Option 3 — All Blue (#364CE4)",
    subtitle: "#364CE4 line, text, aura, button & rings",
    auraColor: "blue",
  },
];

export default function App() {
  const [transcript, setTranscript] = useState(INITIAL_TEXT);
  const [rawTail, setRawTail] = useState(0);
  const [refinedSet, setRefinedSet] = useState<Set<number>>(new Set());
  const [targetApp, setTargetApp] = useState("grokbot");
  const [displayTargetLabel, setDisplayTargetLabel] = useState("grokbot");
  const displayTargetRef = useRef("grokbot");
  const targetTimerRef = useRef<number | null>(null);
  const [targetFocused, setTargetFocused] = useState(true);
  const [connected, setConnected] = useState(true);
  const [recordingMap, setRecordingMap] = useState<Record<string, boolean>>({});
  // Dot taps while connected: 1st -> "Connected to Mac" banner, 2nd -> Disconnect button
  const [showBanner, setShowBanner] = useState(false);
  const [dotArmed, setDotArmed] = useState(false);
  const [showDisconnect, setShowDisconnect] = useState(false);
  const [micActive, setMicActive] = useState(false);
  const [simActive, setSimActive] = useState(false);
  const [voiceLevel, setVoiceLevel] = useState(0);
  const [activeTab, setActiveTab] = useState<"mobile" | "menubar" | "changes">("mobile");

  // PIN sheet state (start open on the middle dark screen phone2)
  const [pinPhoneId, setPinPhoneId] = useState<string | null>("phone2");
  const [pinConnecting, setPinConnecting] = useState(false);
  const [pinTitle, setPinTitle] = useState("Connect to Mac");
  const [pinDigits, setPinDigits] = useState(["", "", "", ""]);
  const pinRefs = useRef<Array<HTMLInputElement | null>>([]);

  // Audio + Speech refs
  const audioCtxRef = useRef<AudioContext | null>(null);
  const micStreamRef = useRef<MediaStream | null>(null);
  const rafRef = useRef<number | null>(null);
  const recRef = useRef<any>(null);
  const simTimerRef = useRef<number | null>(null);
  const canvasRefs = useRef<Record<string, HTMLCanvasElement | null>>({});
  const txtRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const bandsRef = useRef<Float32Array>(new Float32Array(9));

  const anyRecording = Object.values(recordingMap).some(Boolean);
  // Same rules as the Android app: banner > dictating > idle (app name, grey)
  const targetLabel = !connected
    ? "Not connected"
    : showBanner
      ? (targetFocused ? "Connected to Mac" : "Connected · no textbox")
      : anyRecording
        ? (targetFocused ? `dictating in ${targetApp}…` : "no textbox")
        : (targetApp || "ready");
  const targetTone = !connected
    ? "error"
    : showBanner || anyRecording
      ? (targetFocused ? "focused" : "error")
      : "idle";

  useEffect(() => {
    if (targetTimerRef.current) {
      clearTimeout(targetTimerRef.current);
      targetTimerRef.current = null;
    }
    const from = displayTargetRef.current;
    const to = targetLabel;
    if (from === to) return;

    let prefixLen = 0;
    while (prefixLen < from.length && prefixLen < to.length && from[prefixLen] === to[prefixLen]) {
      prefixLen++;
    }

    let cur = from;
    const stepErase = () => {
      if (cur.length > prefixLen) {
        cur = cur.slice(0, -1);
        displayTargetRef.current = cur;
        setDisplayTargetLabel(cur);
        targetTimerRef.current = window.setTimeout(stepErase, 28 + Math.random() * 20);
      } else {
        targetTimerRef.current = window.setTimeout(stepType, 90);
      }
    };
    const stepType = () => {
      if (cur.length < to.length) {
        cur = to.slice(0, cur.length + 1);
        displayTargetRef.current = cur;
        setDisplayTargetLabel(cur);
        targetTimerRef.current = window.setTimeout(stepType, 36 + Math.random() * 26);
      } else {
        targetTimerRef.current = null;
      }
    };
    stepErase();

    return () => {
      if (targetTimerRef.current) {
        clearTimeout(targetTimerRef.current);
        targetTimerRef.current = null;
      }
    };
  }, [targetLabel]);

  useEffect(() => {
    if (!showBanner) return;
    const t = window.setTimeout(() => setShowBanner(false), 1800);
    return () => clearTimeout(t);
  }, [showBanner]);
  useEffect(() => {
    if (!dotArmed) return;
    const t = window.setTimeout(() => setDotArmed(false), 4000);
    return () => clearTimeout(t);
  }, [dotArmed]);
  useEffect(() => {
    if (!showDisconnect) return;
    const t = window.setTimeout(() => setShowDisconnect(false), 5000);
    return () => clearTimeout(t);
  }, [showDisconnect]);
  useEffect(() => {
    if (!connected) {
      setShowBanner(false);
      setDotArmed(false);
      setShowDisconnect(false);
    }
  }, [connected]);

  function handleDotClick(phoneId: string) {
    if (!connected) { openPinSheet(phoneId); return; }
    if (!dotArmed) { setShowBanner(true); setDotArmed(true); }
    else { setShowDisconnect(true); }
  }

  function disconnectPhone() {
    setConnected(false);
    setRecordingMap({});
    setShowDisconnect(false);
    setDotArmed(false);
  }

  function pressReturnOnMac() {
    setTranscript("");
    setRawTail(0);
    setRefinedSet(new Set());
  }

  useEffect(() => {
    Object.values(txtRefs.current).forEach((el) => {
      if (el) el.scrollTop = el.scrollHeight;
    });
  }, [transcript]);

  function drawAuras(bands: Float32Array) {
    VARIANTS.forEach((v) => {
      const canvas = canvasRefs.current[v.id];
      if (!canvas) return;
      const w = canvas.clientWidth || 306;
      const h = canvas.clientHeight || 200;
      if (canvas.width !== w || canvas.height !== h) {
        canvas.width = w;
        canvas.height = h;
      }
      const ctx = canvas.getContext("2d");
      if (!ctx) return;
      ctx.clearRect(0, 0, w, h);

      const padX = 26;
      const usableW = w - padX * 2;
      const step = usableW / 8;
      const phase = performance.now() * 0.0035;

      ctx.beginPath();
      ctx.moveTo(padX, 0);
      const pts: { x: number; y: number }[] = [];
      for (let i = 0; i < 9; i++) {
        const norm = (i / 8) * 2 - 1;
        const edgeTaper = 1 - Math.pow(norm, 4) * 0.75;
        const flow = 0.5 + 0.5 * Math.sin(phase + i * 0.85);
        const x = padX + i * step;
        const depth = (6 + bands[i] * 58 * (0.65 + 0.35 * flow)) * edgeTaper;
        pts.push({ x, y: Math.min(h - 10, depth) });
      }
      ctx.lineTo(pts[0].x, pts[0].y);
      for (let i = 0; i < pts.length - 1; i++) {
        const mx = (pts[i].x + pts[i + 1].x) / 2;
        const my = (pts[i].y + pts[i + 1].y) / 2;
        ctx.quadraticCurveTo(pts[i].x, pts[i].y, mx, my);
      }
      ctx.lineTo(pts[pts.length - 1].x, pts[pts.length - 1].y);
      ctx.lineTo(w - padX, 0);
      ctx.closePath();

      const grad = ctx.createLinearGradient(0, 0, 0, h * 0.75);
      if (v.auraColor === "green") {
        grad.addColorStop(0, "rgba(66, 189, 73, 0.22)");
        grad.addColorStop(0.5, "rgba(66, 189, 73, 0.08)");
        grad.addColorStop(1, "rgba(66, 189, 73, 0)");
      } else {
        grad.addColorStop(0, "rgba(54, 76, 228, 0.22)");
        grad.addColorStop(0.5, "rgba(54, 76, 228, 0.08)");
        grad.addColorStop(1, "rgba(54, 76, 228, 0)");
      }
      ctx.fillStyle = grad;
      ctx.fill();
    });
  }

  function stopMic() {
    if (rafRef.current) cancelAnimationFrame(rafRef.current);
    rafRef.current = null;
    if (recRef.current) {
      try { recRef.current.stop(); } catch {}
      recRef.current = null;
    }
    if (micStreamRef.current) {
      micStreamRef.current.getTracks().forEach((t) => t.stop());
      micStreamRef.current = null;
    }
    if (audioCtxRef.current) {
      audioCtxRef.current.close();
      audioCtxRef.current = null;
    }
    setMicActive(false);
    setVoiceLevel(0);
    setRecordingMap({});
  }

  async function toggleMic() {
    if (micActive) {
      stopMic();
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      micStreamRef.current = stream;
      const ctx = new (window.AudioContext || (window as any).webkitAudioContext)();
      audioCtxRef.current = ctx;
      const src = ctx.createMediaStreamSource(stream);
      const analyser = ctx.createAnalyser();
      analyser.fftSize = 256;
      analyser.smoothingTimeConstant = 0.35;
      src.connect(analyser);

      const data = new Uint8Array(analyser.frequencyBinCount);
      const freq = new Uint8Array(analyser.frequencyBinCount);
      let smoothed = 0;
      let speechWorking = false;
      const gibberish: string[] = [];
      let lastGibAt = 0;

      setTranscript("");
      setRawTail(0);
      setRefinedSet(new Set());
      setMicActive(true);
      setRecordingMap({ phone1: true, phone2: true, phone3: true });

      const SR = (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;
      if (SR) {
        try {
          const rec = new SR();
          rec.continuous = true;
          rec.interimResults = true;
          rec.lang = "en-US";
          let finals = "";
          rec.onresult = (ev: any) => {
            speechWorking = true;
            let interim = "";
            for (let i = ev.resultIndex; i < ev.results.length; i++) {
              const t = ev.results[i][0].transcript;
              if (ev.results[i].isFinal) finals += t + " ";
              else interim += t;
            }
            setTranscript((finals + interim).trim());
          };
          rec.onerror = () => { speechWorking = false; };
          rec.onend = () => {
            if (micStreamRef.current && recRef.current) {
              try { rec.start(); } catch {}
            }
          };
          rec.start();
          recRef.current = rec;
        } catch {}
      }

      const tick = () => {
        analyser.getByteTimeDomainData(data);
        analyser.getByteFrequencyData(freq);
        let sum = 0;
        for (let i = 0; i < data.length; i++) {
          const v = (data[i] - 128) / 128;
          sum += v * v;
        }
        const rms = Math.sqrt(sum / data.length);
        const gated = Math.max(0, rms - 0.012);
        const target = Math.min(1, gated * 7.5);
        const coeff = target > smoothed ? 0.55 : 0.25;
        smoothed = smoothed * (1 - coeff) + target * coeff;
        setVoiceLevel(smoothed);

        for (let b = 0; b < 9; b++) {
          const dist = Math.abs(b - 4);
          const bin = Math.min(freq.length - 1, 2 + Math.round(dist * 4));
          const raw = Math.max(0, freq[bin] / 255 - 0.08) * 1.25;
          const val = Math.min(1, raw * (0.4 + smoothed * 0.9));
          const c = val > bandsRef.current[b] ? 0.5 : 0.22;
          bandsRef.current[b] = bandsRef.current[b] * (1 - c) + val * c;
        }
        drawAuras(bandsRef.current);

        const now = performance.now();
        if (!speechWorking && rms > 0.025 && now - lastGibAt > 260) {
          lastGibAt = now;
          gibberish.push(GIBBERISH_POOL[gibberish.length % GIBBERISH_POOL.length]);
          setTranscript(gibberish.join(" "));
        }
        rafRef.current = requestAnimationFrame(tick);
      };
      tick();
    } catch (err: any) {
      alert("Could not access Mac microphone: " + err.message);
      stopMic();
    }
  }

  function toggleSim() {
    if (simTimerRef.current) {
      clearInterval(simTimerRef.current);
      simTimerRef.current = null;
      setSimActive(false);
      setRecordingMap({});
      return;
    }
    let idx = 0;
    setTranscript("");
    setSimActive(true);
    setRecordingMap({ phone1: true, phone2: true, phone3: true });
    drawAuras(new Float32Array([0.15, 0.28, 0.42, 0.58, 0.72, 0.55, 0.38, 0.25, 0.14]));
    simTimerRef.current = window.setInterval(() => {
      const stage = SIM_STAGES[idx];
      setTranscript(stage.text);
      setRawTail(stage.raw || 0);
      setRefinedSet(new Set(stage.refinedIndices || []));
      idx++;
      if (idx >= SIM_STAGES.length) {
        clearInterval(simTimerRef.current!);
        simTimerRef.current = null;
        setTimeout(() => {
          setSimActive(false);
          setRecordingMap({});
        }, 700);
      }
    }, 650);
  }

  function openPinSheet(phoneId = "phone2") {
    setPinConnecting(false);
    setPinTitle("Connect to Mac");
    setPinDigits(["", "", "", ""]);
    setPinPhoneId(phoneId);
    setTimeout(() => pinRefs.current[0]?.focus(), 50);
  }

  function handlePinChange(idx: number, val: string) {
    const clean = val.replace(/\D/g, "").slice(0, 1);
    const next = [...pinDigits];
    next[idx] = clean;
    setPinDigits(next);
    if (clean && idx < 3) {
      pinRefs.current[idx + 1]?.focus();
    }
    if (next.every((d) => d.length === 1)) {
      setTimeout(() => {
        setPinConnecting(true);
        const base = "Connect";
        let cur = "Connect to Mac";
        const eraseTick = () => {
          if (cur.length > base.length) {
            cur = cur.slice(0, -1);
            setPinTitle(cur);
            setTimeout(eraseTick, 45 + Math.random() * 35);
          } else {
            const suffix = "ing...";
            let k = 0;
            setTimeout(function typeTick() {
              k++;
              setPinTitle(base + suffix.slice(0, k));
              if (k < suffix.length) {
                setTimeout(typeTick, 55 + Math.random() * 40);
              } else {
                setTimeout(() => {
                  setPinPhoneId(null);
                  setConnected(true);
                  setTargetFocused(true);
                  setTimeout(() => setPinConnecting(false), 550);
                }, 900);
              }
            }, 180);
          }
        };
        eraseTick();
      }, 260);
    }
  }

  function renderWords() {
    const trimmed = transcript.trim();
    if (!trimmed) return <span className="cursor-bar" />;
    const parts = trimmed.split(/\s+/);
    const n = parts.length;
    return (
      <>
        {parts.map((w, i) => {
          let cls = "";
          if (rawTail > 0 && i >= n - rawTail) cls = "word-raw";
          else if (refinedSet.has(i)) cls = "word-refined";
          else if (i === n - 1) cls = "word-latest";
          else if (i === n - 2) cls = "word-prev1";
          else if (i === n - 3) cls = "word-prev2";
          return (
            <React.Fragment key={i}>
              <span className={cls}>{w}</span>
              {i < n - 1 ? " " : ""}
            </React.Fragment>
          );
        })}
        <span className="cursor-bar" />
      </>
    );
  }

  return (
    <div className="page-root">
      <div className="toolbar">
        <div className="toolbar-title">
          <h1>PixMickey — Airy UI Exploration</h1>
          <span>Click any element to inspect with Scootch, or test live mic breathing &amp; PIN pairing.</span>
        </div>
        <div className="toolbar-actions">
          <div className="tab-pills">
            <button
              className={`tab-pill ${activeTab === "mobile" ? "active" : ""}`}
              onClick={() => setActiveTab("mobile")}
            >
              Mobile UI
            </button>
            <button
              className={`tab-pill ${activeTab === "menubar" ? "active" : ""}`}
              onClick={() => setActiveTab("menubar")}
            >
              Mac Menu Bar Icon
            </button>
            <button
              className={`tab-pill ${activeTab === "changes" ? "active" : ""}`}
              onClick={() => setActiveTab("changes")}
            >
              Android changes
            </button>
          </div>
          <button className="pill-btn primary" onClick={toggleMic}>
            {micActive ? "Stop Mac Mic" : "Use Mac Mic Breathing"}
          </button>
          <button className="pill-btn" onClick={toggleSim}>
            {simActive ? "Stop Simulation" : "Simulate Live + Fix"}
          </button>
          <button
            className={`pill-btn ${targetApp === "grokbot" && targetFocused ? "active" : ""}`}
            onClick={() => { setTargetApp("grokbot"); setTargetFocused(true); }}
          >
            grokbot
          </button>
          <button
            className={`pill-btn ${targetApp === "antigravity ide" && targetFocused ? "active" : ""}`}
            onClick={() => { setTargetApp("antigravity ide"); setTargetFocused(true); }}
          >
            antigravity
          </button>
          <button
            className={`pill-btn ${!targetFocused ? "active" : ""}`}
            onClick={() => setTargetFocused(false)}
          >
            no textbox
          </button>
          <button className="pill-btn" onClick={pressReturnOnMac}>
            Return on Mac (clear)
          </button>
          <button
            className={`pill-btn ${pinPhoneId ? "active" : ""}`}
            onClick={() => (pinPhoneId ? setPinPhoneId(null) : openPinSheet("phone2"))}
          >
            PIN Sheet
          </button>
        </div>
      </div>

      {activeTab === "menubar" ? (
        <MacMenuBarLab voiceLevel={voiceLevel} />
      ) : activeTab === "changes" ? (
        <ChangesList />
      ) : (
        <div className="grid">
        {VARIANTS.map((v) => {
          const isRec = !!recordingMap[v.id];
          return (
            <div className="concept" key={v.id}>
              <div
                className={`${v.className} ${isRec ? "is-recording" : ""} ${micActive ? "mic-live" : ""} ${!connected ? "is-error-state" : ""}`}
                style={{ "--voice-level": voiceLevel.toFixed(3) } as React.CSSProperties}
              >
                <div className="p1-top">
                  {showDisconnect && connected && (
                    <button className="disconnect-pill" onClick={disconnectPhone}>Disconnect</button>
                  )}
                  <span
                    className={`status-dot ${!connected ? "is-error" : ""}`}
                    onClick={() => handleDotClick(v.id)}
                  />
                </div>
                <div className="transcript-shell">
                  <div className="transcript-area" ref={(el) => { txtRefs.current[v.id] = el; }}>
                    <div className="transcript-spacer" />
                    <div>{renderWords()}</div>
        </div>
        </div>
                <div className="radial-dome">
                  <canvas className="aura-canvas" ref={(el) => { canvasRefs.current[v.id] = el; }} />
                  <div className={`below-line-target ${targetTone === "idle" ? "" : targetTone}`}>
                    {connected ? (
                      displayTargetLabel || "\u00A0"
                    ) : (
                      <>
                        <div>Not connected</div>
                        <div className="target-sub">
                          Tap on the{" "}
                          <button
                            type="button"
                            className="pair-dot-link"
                            onClick={() => openPinSheet(v.id)}
                          >
                            dot
                          </button>{" "}
                          to pair
                        </div>
                      </>
                    )}
                  </div>
                </div>
                <div className="rec-wrap">
                  <button
                    className="rec-btn"
                    aria-label="Toggle dictation"
                    onClick={() => {
                      if (!connected) { openPinSheet(v.id); return; }
                      setRecordingMap((prev) => ({ ...prev, [v.id]: !prev[v.id] }));
                    }}
                  >
                    <svg className="rec-ring rec-ring-1" viewBox="0 0 88 88" fill="none"><circle cx="44" cy="44" r="30" stroke="currentColor" strokeWidth="1" /></svg>
                    <svg className="rec-ring rec-ring-2" viewBox="0 0 88 88" fill="none"><circle cx="44" cy="44" r="34" stroke="currentColor" strokeWidth="1" /></svg>
                    <svg className="rec-ring rec-ring-3" viewBox="0 0 88 88" fill="none"><circle cx="44" cy="44" r="38" stroke="currentColor" strokeWidth="1" /></svg>
                    <span className="rec-core">
                      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round">
                        <rect x="8.5" y="2.5" width="7" height="11" rx="3.5" />
                        <path d="M5 10.5a7 7 0 0 0 14 0" />
                        <line x1="12" y1="17.5" x2="12" y2="21.5" />
                      </svg>
                      <span className="stop-sq" />
                    </span>
                  </button>
        </div>

                <div className={`pin-sheet ${pinPhoneId === v.id ? "open" : ""} ${pinConnecting && pinPhoneId === v.id ? "is-connecting" : ""}`}>
                  <div className="pin-title">{pinTitle}</div>
                  <div className="pin-body">
                    <div className="pin-sub">Enter the 4-digit PIN on your Mac</div>
                    <div className="pin-boxes">
                      {pinDigits.map((d, idx) => (
                        <input
                          key={idx}
                          ref={(el) => { if (pinPhoneId === v.id) pinRefs.current[idx] = el; }}
                          className="pin-input"
                          maxLength={1}
                          inputMode="numeric"
                          value={d}
                          onChange={(e) => handlePinChange(idx, e.target.value)}
                          onKeyDown={(e) => {
                            if (e.key === "Backspace" && !pinDigits[idx] && idx > 0) {
                              pinRefs.current[idx - 1]?.focus();
                            }
                          }}
                        />
                      ))}
                    </div>
                    <button className="pin-cancel" onClick={() => setPinPhoneId(null)}>Cancel</button>
                  </div>
                </div>
        </div>
              <div className="concept-meta">
                <h2>{v.title}</h2>
                <p>{v.subtitle}</p>
        </div>
        </div>
          );
        })}
        </div>
      )}
    </div>
  );
}


const CHANGES: { area: string; items: string[] }[] = [
  {
    area: "Status dot (top right)",
    items: [
      "Green whenever the phone is connected and paired. Before, it also needed a text box to be focused on the Mac, so it often stayed grey while connected.",
      "Grey only when not connected.",
    ],
  },
  {
    area: "Dot taps while connected",
    items: [
      "1st tap: the label shows \"Connected to Mac\" for about 1.8 seconds.",
      "2nd tap (within 4 seconds): a Disconnect button appears left of the dot for 5 seconds.",
      "Tapping Disconnect unpairs the phone: the dot goes grey and the screen shows \"Not connected\". Typing the Mac's PIN again pairs it back; no Connect click on the Mac.",
      "When not connected, tapping the dot still opens the PIN sheet.",
    ],
  },
  {
    area: "Label under the divider",
    items: [
      "Idle (not dictating): just the app name, in grey, e.g. \"antigravity ide\". The old \"ready\" text is only a fallback when the Mac hasn't sent an app name yet.",
      "Dictating in a text box: \"dictating in <app>...\" in green (was \"typing in <app>...\").",
      "Dictating with no text box focused: \"no textbox\".",
      "\"Connected to Mac\" / \"Connected · no textbox\" banner after the first dot tap.",
    ],
  },
  {
    area: "Transcript text",
    items: [
      "Pressing Return on the Mac (message sent) clears the transcript on the phone, so the next dictation starts fresh. Use the \"Return on Mac (clear)\" button above.",
      "Deleting text on the Mac does not clear the phone yet.",
      "Blinking green cursor while recording is unchanged. A \"...\" marker for raw text was tried on the phone and removed: it will live in the Mac text field instead.",
    ],
  },
  {
    area: "How to try it in this preview",
    items: [
      "Mobile UI tab: tap the dot once, then again for Disconnect.",
      "Use the grokbot / antigravity / no textbox buttons, then press \"Simulate Live + Fix\" or the red mic to see idle vs dictating labels.",
      "This is a mock. The real phone app only changes after it is rebuilt and installed.",
    ],
  },
];

function ChangesList() {
  return (
    <div className="changes-wrap">
      <h2>Android app changes</h2>
      <p className="changes-sub">UI and interaction changes made to the phone app, compared with the previous build.</p>
      {CHANGES.map((c) => (
        <section className="changes-card" key={c.area}>
          <h3>{c.area}</h3>
          <ul>
            {c.items.map((it, i) => (
              <li key={i}>{it}</li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}
