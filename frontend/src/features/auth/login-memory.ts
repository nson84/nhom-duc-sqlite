type LoginAccount = "admin" | "phanphoi" | "xuong";
const KEY = "aluminum.last-login";
// Only the last account is persisted. Passwords stay in this tab's memory.
const passwords = new Map<string, string>();

export function getLastLogin(): { username: LoginAccount; password: string } {
  let saved: string | null = null;
  try { saved = localStorage.getItem(KEY); } catch { /* Storage can be disabled. */ }
  const username = saved === "phanphoi" || saved === "xuong" ? saved : "admin";
  return { username, password: passwordForAccount(username) };
}

export function passwordForAccount(username: LoginAccount): string {
  return passwords.get(username) ?? "";
}

export function rememberLogin(username: LoginAccount, password: string) {
  passwords.set(username, password);
  rememberAccount(username);
}

export function rememberAccount(username: string) {
  if (username !== "admin" && username !== "phanphoi" && username !== "xuong") return;
  try { localStorage.setItem(KEY, username); } catch { /* Login still succeeds. */ }
}

export function forgetLoginPassword(username: string) {
  passwords.delete(username);
}
