export const MASKED_SECRET = '••••••••';

export const isSecretExpired = (expiresAt: string, now = Date.now()) => {
  const expiresAtMs = Date.parse(expiresAt);
  if (!Number.isFinite(expiresAtMs) || !Number.isFinite(now)) {
    return true;
  }
  return expiresAtMs <= now;
};

export const remainingSeconds = (expiresAt: string, now = Date.now()) => {
  const expiresAtMs = Date.parse(expiresAt);
  if (!Number.isFinite(expiresAtMs) || !Number.isFinite(now)) {
    return 0;
  }
  return Math.max(0, Math.ceil((expiresAtMs - now) / 1000));
};
