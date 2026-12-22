/* The Mac installer (DMG) window at real size. The background is made from mac/dmg.png by mac/dmg/background.swift
   (copy in public/dmg). Sizes and positions match mac/dmg/settings.py. */
const WINDOW = { width: 922, height: 518 };
const ICON = 145;
const ITEMS = [
  { label: "Mickey", src: "/dmg/app.png", x: 197, y: 257 },
  { label: "Applications", src: "/dmg/applications.png", x: 725, y: 256 },
];

export default function DmgLab() {
  return (
    <div style={{ display: "flex", justifyContent: "center", padding: "48px 0" }}>
      <div style={{ width: WINDOW.width, borderRadius: 12, overflow: "hidden", boxShadow: "0 24px 60px rgba(0,0,0,.25)" }}>
        <div style={{ height: 28, background: "#2b2b2d", color: "#d8d8da", display: "flex", alignItems: "center", gap: 8, padding: "0 10px", fontSize: 12 }}>
          {["#ff5f57", "#febc2e", "#28c840"].map((c) => (
            <span key={c} style={{ width: 12, height: 12, borderRadius: 6, background: c }} />
          ))}
          <span style={{ marginLeft: 8 }}>Mickey</span>
        </div>
        <div style={{ position: "relative", height: WINDOW.height, background: "url(/dmg/background.png) 0 0 / 100% 100%" }}>
          {ITEMS.map((item) => (
            <div key={item.label} style={{ position: "absolute", left: item.x - ICON / 2, top: item.y - ICON / 2, width: ICON, textAlign: "center" }}>
              <img src={item.src} width={ICON} height={ICON} alt="" draggable={false} />
                          </div>
          ))}
        </div>
      </div>
    </div>
  );
}
