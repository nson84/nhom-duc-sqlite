import axios from "axios";
import { authStore } from "../features/auth/auth-store";
import { shopStore } from "../features/shop/shop-store";
import { workingYearStore } from "../features/dashboard/working-year";
import { toApiError } from "./error-handler";
import { apiBaseUrl } from "./api-base-url";

export const api = axios.create({
  baseURL: apiBaseUrl,
  timeout: 15000,
});

api.interceptors.request.use((config) => {
  const session = authStore.get();
  if (session && config.url !== "/api/v1/auth/login" && config.url !== "/api/v1/auth/first-run-password") {
    config.headers.Authorization = `Bearer ${session.token}`;
  }
  config.headers["X-Shop-Code"] = shopStore.get();
  const workingYear = workingYearStore.get(shopStore.get());
  if (config.url?.startsWith("/api/v1/stock-documents") || config.url?.startsWith("/api/v1/finance/transactions") || config.url?.startsWith("/api/v1/attendance/") || config.url?.startsWith("/api/v1/payroll/") || config.url?.startsWith("/api/v1/factory/")) {
    config.params = { workingYear: workingYear.year, workingMonth: workingYear.month, ...config.params };
  }
  return config;
});

const sessionChecks = new Map<string, Promise<void>>();
function verifyRejectedSession(token: string) {
  const existing = sessionChecks.get(token);
  if (existing) return existing;
  const check = axios.get("/api/v1/auth/me", {
    baseURL: apiBaseUrl, timeout: 5000, headers: { Authorization: "Bearer " + token },
  }).then(() => undefined).catch(error => {
    const result = toApiError(error);
    if (result.status === 401 && result.code === "UNAUTHORIZED" && authStore.get()?.token === token) {
      console.warn("Phiên đăng nhập bị máy chủ từ chối", result.message);
      authStore.clear();
    }
  }).finally(() => sessionChecks.delete(token));
  sessionChecks.set(token, check);
  return check;
}

api.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    const apiError = toApiError(error);
    const current = authStore.get();
    const sentToken = axios.isAxiosError(error) ? error.config?.headers?.Authorization : undefined;
    if (apiError.status === 401 && apiError.code === "UNAUTHORIZED" &&
        current && sentToken === `Bearer ${current.token}`) {
      void verifyRejectedSession(current.token);
    }
    if (apiError.code === "PASSWORD_CHANGE_REQUIRED") {
      const session = authStore.get();
      if (session && sentToken === `Bearer ${session.token}`) {
        authStore.set({ ...session, mustChangePassword: true });
      }
    }
    return Promise.reject(apiError);
  },
);
