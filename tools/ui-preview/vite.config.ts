import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import scootchNotes from "scootch/vite";

export default defineConfig({
  plugins: [react(), scootchNotes()],
  server: {
    port: 8770,
    strictPort: true,
  },
});
