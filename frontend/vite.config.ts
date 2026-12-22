import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

const desktopApi = "http://127.0.0.1:18080";
const apiTarget = process.env.ALUMINUM_WEB_API_TARGET ?? desktopApi;

export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: {
    port: 15000,
    strictPort: true,
    host: "127.0.0.1",
    proxy: {
      "/api": {
        target: apiTarget,
        changeOrigin: true,
        configure(proxy) {
          proxy.on("proxyReq", (outgoing, request) => {
            // Forward only same-origin requests from our local UI as desktop API requests.
            const { host, origin } = request.headers;
            if (apiTarget === desktopApi && host && /^(127\.0\.0\.1|localhost):\d+$/.test(host)
                && origin === `http://${host}`) {
              outgoing.setHeader("Origin", desktopApi);
            }
          });
        },
      },
    },
  },
});
