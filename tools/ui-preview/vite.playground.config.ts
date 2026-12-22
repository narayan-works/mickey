import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// The interactive demos in the docs, built into the explorations site: `npx vite build -c vite.playground.config.ts`
export default defineConfig({
  root: "playground",
  base: "./",
  publicDir: false,
  plugins: [react()],
  build: { outDir: "../../../../interactions/dev-tools/public/mickey/docs/playground/app", emptyOutDir: true },
});
