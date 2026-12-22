// The docs playground: the preview's own motion lab and phone screen, without the notes and design tools.
import { createRoot } from "react-dom/client";
import App from "../src/App";
import MotionLab from "../src/MotionLab";
import "../src/App.css";
import "./embed.css";

const phone = new URLSearchParams(location.search).get("tab") === "mobile";
createRoot(document.getElementById("root")!).render(phone ? <App /> : <div className="page-root"><MotionLab voiceLevel={0} /></div>);
// The preview starts with the menu open, which covers the state buttons here: start it closed.
if (!phone) requestAnimationFrame(() => document.querySelector<HTMLButtonElement>(".mo-icon.open")?.click());
