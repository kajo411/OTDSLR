import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { resolve } from "node:path";

export default defineConfig({
  plugins: [react()],
  base: "/assets/react-ui/",
  build: {
    outDir: resolve(__dirname, "../app/src/main/assets/react-ui"),
    emptyOutDir: true,
    assetsDir: "static"
  }
});