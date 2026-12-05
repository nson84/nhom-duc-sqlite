import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: {
    port: 15000,
    strictPort: true,
    host: "127.0.0.1",
    proxy: { "/api": process.env.ALUMINUM_WEB_API_TARGET ?? "http://127.0.0.1:8080" },
  },
});
