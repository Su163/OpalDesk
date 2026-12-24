import { FULL_SHA256_HEX_LEN, normalizeHexFingerprint } from './desktop_bridge_policy.js';
import { DEFAULT_CAST_PORT, parseCastPort } from './endpoint.js';

// Discovery supplies a route, never identity. Only one unambiguous endpoint
// advertising this saved full pin may replace the remembered host and port.
export function resolveRecentDeviceRoute(saved, advertisements = []) {
  const fingerprint = normalizeHexFingerprint(saved.certFingerprint);
  const certFingerprint = fingerprint.length === FULL_SHA256_HEX_LEN ? fingerprint : '';
  const fallback = { host: saved.host, port: saved.port ?? DEFAULT_CAST_PORT, certFingerprint };
  if (!certFingerprint) return fallback;

  let candidate = null;
  for (const device of advertisements) {
    const pin = normalizeHexFingerprint(device?.fingerprintPrefix || device?.fingerprint);
    const host = typeof device?.host === 'string' ? device.host.trim() : '';
    const port = device?.port == null ? null : parseCastPort(device.port);
    if (pin !== certFingerprint || !host || port === null) continue;
    if (candidate && (candidate.host !== host || candidate.port !== port)) return fallback;
    candidate = { host, port, certFingerprint };
  }
  return candidate ?? fallback;
}
