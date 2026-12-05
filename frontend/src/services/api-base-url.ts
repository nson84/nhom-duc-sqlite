import { isTauri } from "@tauri-apps/api/core";

export const apiBaseUrl = isTauri()
  ? "http://127.0.0.1:18080"
  : (import.meta.env.VITE_API_BASE_URL ?? (import.meta.env.DEV ? "" : "http://127.0.0.1:8080"));
