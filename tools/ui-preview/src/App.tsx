import React, { useEffect, useRef, useState } from "react";
import "./App.css";
import { SlidersHorizontal } from "lucide-react";
import LogoStudio from "./Logo";
import MotionLab from "./MotionLab";
import MacMenuBarLab from "./MacMenuBarLab";
import DmgLab from "./DmgLab";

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
    title: "01 Blue aura",
    subtitle: "#364CE4 aura · red mic",
    auraColor: "blue",
  },
  {
    id: "phone2",
    className: "phone phone-green",
    title: "02 Dark green",
    subtitle: "#1E2228 canvas · #42BD49 everything",
    auraColor: "green",
  },
  {
    id: "phone3",
    className: "phone phone-blue",
    title: "03 All blue",
    subtitle: "#364CE4 everything",
    auraColor: "blue",
  },
];

// A snapping slider: a recessed track, a round knob, labelled stops. "Normal" is marked with a bar.
function StepSlider({ title, labels, value, onChange, barAt, head, sample }: { title: string; labels: string[]; value: number; onChange: (n: number) => void; barAt?: number; head?: string; sample?: string }) {
  const n = labels.length;
  const at = (i: number) => `calc(20px + (100% - 40px) * ${i / (n - 1)})`;
  return (
    <div className="step-slider">
      {sample !== undefined && <div className="room-sample">{sample}</div>}
      {head !== undefined && <div className="room-emoji">{head}</div>}
      <div
        className="room-track"
        onPointerDown={(e) => {
          const el = e.currentTarget;
          const pick = (clientX: number) => {
            const r = el.getBoundingClientRect();
            const t = Math.max(0, Math.min(1, (clientX - r.left - 20) / (r.width - 40)));
            onChange(Math.round(t * (n - 1)));
          };
          pick(e.clientX);
          el.setPointerCapture(e.pointerId);
          el.onpointermove = (ev) => pick(ev.clientX);
          el.onpointerup = () => { el.onpointermove = null; el.onpointerup = null; };
        }}
      >
        {labels.map((l, i) => (
          <span key={l} className={`room-stop ${i === barAt ? "bar" : ""}`} style={{ left: at(i) }} />
        ))}
        <span className="room-thumb" style={{ left: at(value) }} />
      </div>
      <div className="room-labels">
        {labels.map((l, i) => (
          <button key={l} className={i === value ? "on" : ""} onClick={() => onChange(i)}>{l}</button>
        ))}
      </div>
    </div>
  );
}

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
  // "Room" sensitivity: 0 = quiet room (catches soft speech), 1 = loud room (ignores background noise)
  const [roomStep, setRoomStep] = useState(0);
  const [paceStep, setPaceStep] = useState(2);
  const [roomOpenFor, setRoomOpenFor] = useState<string | null>(null);
  const roomHold = useRef<number | null>(null);
  const roomLongPressed = useRef(false);
  const ROOM_STEPS = [
    { label: "Quiet", emoji: "👂🤫", threshold: 0.15 },
    { label: "Normal", emoji: "👂👍", threshold: 0.25 },
    { label: "Loud", emoji: "👂📢", threshold: 0.4 },
    { label: "Very loud", emoji: "👂📢📢", threshold: 0.55 },
  ];
  const PACE_STEPS = [
    { label: "0.25x", pause: 0.9, sample: "I    talk    like    this." },
    { label: "0.5x", pause: 0.55, sample: "I  talk  like  this." },
    { label: "1x", pause: 0.3, sample: "I talk like this." },
    { label: "1.5x", pause: 0.22, sample: "I\u2009talk\u2009like\u2009this." },
    { label: "2x", pause: 0.16, sample: "Italklikethis." },
  ];
  const pauseSeconds = PACE_STEPS[paceStep].pause;        // how long a pause may last before a sentence is closed
  const vadThreshold = ROOM_STEPS[roomStep].threshold;   // what the phone app would hand to the voice detector
  const [micActive, setMicActive] = useState(false);
  const [simActive, setSimActive] = useState(false);
  const [voiceLevel, setVoiceLevel] = useState(0);
  const [activeTab, setActiveTab] = useState<"mobile" | "menubar" | "motion" | "dmg">(
    () => (new URLSearchParams(location.search).get("tab") as "mobile" | null) ?? "motion"
  );

  // PIN sheet state (start open on the middle dark screen phone2)
  const [pinPhoneId, setPinPhoneId] = useState<string | null>("phone2");
  const [pinConnecting, setPinConnecting] = useState(false);
  const [pinTitle, setPinTitle] = useState("Connect to Mac");
  const [pinDigits, setPinDigits] = useState(["", "", "", ""]);
  const pinRefs = useRef<Array<HTMLInputElement | null>>([]);
  const [pinShake, setPinShake] = useState(false);
  const MAC_PIN = "4827";   // the PIN the Mac shows (matches the menu bar popup mock)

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
  // label = [pre][app name][post]; when only pre/post change, the app name stays put
  type TParts = { pre: string; core: string; post: string };
  const targetParts: TParts = !connected
    ? { pre: "", core: "Not connected", post: "" }
    : showBanner
      ? { pre: "", core: targetFocused ? "Connected to Mac" : "Connected · no textbox", post: "" }
      : anyRecording
        ? (targetFocused ? { pre: "dictating in ", core: targetApp, post: "…" } : { pre: "", core: "no textbox", post: "" })
        : { pre: "", core: targetApp || "ready", post: "" };
  const targetLabel = targetParts.pre + targetParts.core + targetParts.post;
  const targetTone = !connected
    ? "error"
    : showBanner || anyRecording
      ? (targetFocused ? "focused" : "error")
      : "idle";

  const shownPartsRef = useRef<TParts>({ pre: "", core: "grokbot", post: "" });
  useEffect(() => {
    if (targetTimerRef.current) {
      clearTimeout(targetTimerRef.current);
      targetTimerRef.current = null;
    }
    const to = targetParts;
    const from = shownPartsRef.current;
    if (from.pre === to.pre && from.core === to.core && from.post === to.post) return;
    const lcp = (a: string, b: string) => { let i = 0; while (i < a.length && i < b.length && a[i] === b[i]) i++; return i; };
    const show = (p: TParts) => {
      shownPartsRef.current = p;
      displayTargetRef.current = p.pre + p.core + p.post;
      setDisplayTargetLabel(displayTargetRef.current);
    };
    let cur = from;
    const steps: Array<() => boolean> = [];  // each returns true if it did something
    const sameCore = from.core === to.core;
    let phase = 0;
    const tick = () => {
      let delay = 30 + Math.random() * 20;
      if (sameCore) {
        // only the words around the app name change
        if (cur.post.length > lcp(cur.post, to.post)) { cur = { ...cur, post: cur.post.slice(0, -1) }; }
        else if (cur.pre.length > lcp(cur.pre, to.pre)) { cur = { ...cur, pre: cur.pre.slice(0, -1) }; }
        else if (cur.pre.length < to.pre.length) { cur = { ...cur, pre: to.pre.slice(0, cur.pre.length + 1) }; delay = 40 + Math.random() * 26; }
        else if (cur.post.length < to.post.length) { cur = { ...cur, post: to.post.slice(0, cur.post.length + 1) }; delay = 40 + Math.random() * 26; }
        else { targetTimerRef.current = null; return; }
      } else {
        const fromT = cur.pre + cur.core + cur.post, toT = to.pre + to.core + to.post;
        const keep = lcp(fromT, toT);
        if (phase === 0 && fromT.length > keep) { cur = { pre: "", core: fromT.slice(0, -1), post: "" }; }
        else if (fromT.length < toT.length) { phase = 1; cur = { pre: "", core: toT.slice(0, fromT.length + 1), post: "" }; delay = 40 + Math.random() * 26; }
        else { show(to); targetTimerRef.current = null; return; }
      }
      show(cur);
      targetTimerRef.current = window.setTimeout(tick, delay);
    };
    tick();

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
    if (next.every((d) => d.length === 1) && next.join("") !== MAC_PIN) {
      // wrong PIN: one hard jitter of all the digits, then back to blank
      setTimeout(() => {
        setPinShake(true);
        setTimeout(() => {
          setPinShake(false);
          setPinDigits(["", "", "", ""]);
          pinRefs.current[0]?.focus();
        }, 520);
      }, 120);
      return;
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
          <h1>Mickey</h1>
          <span>Airy UI exploration</span>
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
              Icon
            </button>
            <button
              className={`tab-pill ${activeTab === "motion" ? "active" : ""}`}
              onClick={() => setActiveTab("motion")}
            >
              Motion
            </button>
            <button
              className={`tab-pill ${activeTab === "dmg" ? "active" : ""}`}
              onClick={() => setActiveTab("dmg")}
            >
              DMG
            </button>
          </div>
        </div>
        {activeTab === "mobile" && (
        <div className="toolbar-controls">
          <button className="pill-btn primary" onClick={toggleMic}>
            {micActive ? "Stop mic" : "Live mic"}
          </button>
          <button className="pill-btn" onClick={toggleSim}>
            {simActive ? "Stop" : "Simulate"}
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
            none
          </button>
          <button className="pill-btn" onClick={pressReturnOnMac}>
            Clear
          </button>
          <button
            className={`pill-btn ${pinPhoneId ? "active" : ""}`}
            onClick={() => (pinPhoneId ? setPinPhoneId(null) : openPinSheet("phone2"))}
          >
            PIN
          </button>
        </div>
        )}
      </div>

      {activeTab === "dmg" ? (
        <DmgLab />
      ) : activeTab === "motion" ? (
        <MotionLab voiceLevel={voiceLevel} />
      ) : activeTab === "menubar" ? (
        <LogoStudio />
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
                    onClick={() => {
                      if (roomLongPressed.current) { roomLongPressed.current = false; return; }
                      handleDotClick(v.id);
                    }}
                    onPointerDown={() => {
                      roomLongPressed.current = false;
                      roomHold.current = window.setTimeout(() => {
                        roomLongPressed.current = true;
                        setRoomOpenFor(v.id);
                      }, 450);
                    }}
                    onPointerUp={() => { if (roomHold.current) clearTimeout(roomHold.current); }}
                    onPointerLeave={() => { if (roomHold.current) clearTimeout(roomHold.current); }}
                  />
                </div>
                {roomOpenFor === v.id && (
                  <div className="room-scrim" onClick={() => setRoomOpenFor(null)} />
                )}
                {roomOpenFor === v.id && (
                  <div className="room-panel" onPointerDown={(e) => e.stopPropagation()}>
                    <StepSlider title="" labels={ROOM_STEPS.map((r) => r.label)} value={roomStep} onChange={setRoomStep} barAt={1} head={ROOM_STEPS[roomStep].emoji} />
                    <StepSlider title="" labels={PACE_STEPS.map((r) => r.label)} value={paceStep} onChange={setPaceStep} barAt={2} sample={PACE_STEPS[paceStep].sample} />
                  </div>
                )}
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
                    className={`noise-btn ${roomOpenFor === v.id ? "on" : ""}`}
                    aria-label="Background noise"
                    onClick={() => setRoomOpenFor(roomOpenFor === v.id ? null : v.id)}
                  >
                    <SlidersHorizontal size={21} strokeWidth={1.75} />
                  </button>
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
                    <div className={`pin-boxes ${pinShake ? "is-shaking" : ""}`}>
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

