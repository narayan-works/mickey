import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import Scootch from "scootch";
import App from "./App";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
    <Scootch />
  </StrictMode>
);
