/** 令牌存储：只写 sessionStorage（多标签页隔离；AGENTS §8.4）。 */

const ACCESS_KEY = "wxxm.access_token";
const REFRESH_KEY = "wxxm.refresh_token";

export interface TokenPair {
  accessToken: string;
  refreshToken: string;
}

function storage(): Storage | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    return window.sessionStorage;
  } catch {
    return null;
  }
}

export function getTokens(): TokenPair | null {
  const store = storage();
  if (!store) {
    return null;
  }
  const accessToken = store.getItem(ACCESS_KEY);
  const refreshToken = store.getItem(REFRESH_KEY);
  if (!accessToken || !refreshToken) {
    return null;
  }
  return { accessToken, refreshToken };
}

export function setTokens(tokens: TokenPair): void {
  const store = storage();
  if (!store) {
    return;
  }
  store.setItem(ACCESS_KEY, tokens.accessToken);
  store.setItem(REFRESH_KEY, tokens.refreshToken);
}

export function clearTokens(): void {
  const store = storage();
  if (!store) {
    return;
  }
  store.removeItem(ACCESS_KEY);
  store.removeItem(REFRESH_KEY);
  for (let i = store.length - 1; i >= 0; i--) {
    const key = store.key(i);
    if (key?.startsWith("wxxm.diagnosis.draft.")) store.removeItem(key);
  }
}
