/**
 * Well-known, health, static favicon fallback, and legal routes for Gatolana Worker:
 *   - GET /health
 *   - GET /.well-known/assetlinks.json
 *   - GET /favicon.png
 *   - GET /privacy
 *   - GET /terms
 */

import { Hono } from 'hono';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  type HealthResponse,
  type WorkerEnv,
} from '../types';

export type WellKnownEnv = WorkerEnv & {
  ANDROID_APP_SHA256?: string;
  ASSETS?: {
    fetch: typeof fetch;
  };
};

export interface DigitalAssetLinkEntry {
  relation: string[];
  target: {
    namespace: 'android_app';
    package_name: string;
    sha256_cert_fingerprints: string[];
  };
}

export const GATOLANA_PACKAGE_NAME = 'app.gatolana.mobile';
export const GATOLANA_WORKER_SERVICE = 'gatolana-worker';
export const GATOLANA_WORKER_VERSION = '0.1.0';

// Exact 64x64 PNG bytes matching worker/public/favicon.png (809 bytes) for reliable
// Worker-level fallback when static ASSETS binding is bypassed or unavailable.
const FAVICON_PNG_BASE64 =
  'iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAAC8ElEQVR42u1bPWscMRB16R9xldk/ccR/49jC/yDgwPUBVwEX5gzu3AQSksZlCG5SuLu4MKmDXR5sCBiTOI4vh52MeWsv2WxGsqSVtNqTBh637Ie072l20I1GKyvJkilblhfDLC8mWV4cZHlBgeHg4d2GLoiPs7yYBUhaBLzr2AbxQZYX0x4RbwLvPjAlP+ox8SZGMZPXE+HB7WlJMVARYLrEAkxVoj0tOcYyAWYRCDCTTXIoEgw5ASY+X+LF6+/06XRRAseeBZhwAjif3q4//Uov31/Rl/NbahrO4Rru8TFt5gRw1uHm7kU50qqGe/GMy3dyLoBstFXNpVc4E2D0/JwOP87JtqFNtB2sAAhkuqN9c3sPXa9AX229wooAGBG4qI79/kM0XxB9+0F0cXkPHOMcrukY+jb1CisC6I729a+/pEXAPbpeEbQAGNnLn48TbwLPzBc9FQCujJGsu7kp0Abakn0eQQlgMto6XhG8AK7IV0gCxCLAq5PjElEKMHq7R6tbGyVwHJUAdfIVohGAI7+2sxmHABx5oBkHeifAs3dv6Mn+VvnblnzvBNg+OvyHUDOg6ZLvnQAcuboIuuR7J8CHz2csQRA3IR+cAFwC5Or6/wkNR9SEPNrmEiSdCcAlQxY3/KyuLXkAbXNJkU4zQqr/CGUiqJAX/RPsNCMEcOluZHRE83sT8gCXJULfnSdFRV7AfQpVYMS8AMCxCnnO9duMvvWssCgx2gyIJuACX5tv31laXLQW0EYEEXn0Fdy6APL0onUBExFE5NGHjZUiJytDMhFEMUHnm7dF3unSWFsRfJB3vjgqEwHpbS5djnOi1Ldt8l5Wh2WBEUTrkyUci8jbCHidCSAToQqOomDnkrxXAaoCCV3rfYEEN2NUWT7HPTbrAIIRoAqOslIZXPNUI0SdFEnJps5tp7Y2iqS8lsnV44Lr7121TM57oSTc3ZfLP1ooGX2pbCqWTuXyacNE2jKTNk2lbXNp42TaOpssMrsD8E9nAa3WB9sAAAAASUVORK5CYII=';

let cachedFaviconBytes: Uint8Array<ArrayBuffer> | null = null;

function getFallbackFaviconBytes(): Uint8Array<ArrayBuffer> {
  if (!cachedFaviconBytes) {
    const binary = atob(FAVICON_PNG_BASE64);
    const buffer = new ArrayBuffer(binary.length);
    const bytes = new Uint8Array(buffer);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    cachedFaviconBytes = bytes;
  }
  return cachedFaviconBytes;
}

/**
 * Normalizes a SHA-256 certificate fingerprint into Android Digital Asset Links
 * uppercase colon-separated form (`XX:XX:...`, 32 byte pairs).
 * Accepts colon-separated, hyphen-separated, or contiguous 64-hex-char inputs.
 */
export function normalizeSha256Fingerprint(raw: string): string | null {
  const compact = raw.trim().replace(/[:-]/g, '').toUpperCase();
  if (!/^[0-9A-F]{64}$/.test(compact)) {
    return null;
  }
  const pairs = compact.match(/.{2}/g);
  return pairs ? pairs.join(':') : null;
}

/**
 * Parses configured SHA-256 Android signing certificate fingerprints from
 * `ANDROID_APP_SHA256` (primary) and `ANDROID_RELEASE_SHA256` (Wave 0 contract fallback).
 * Supports single or comma/whitespace-separated fingerprints, normalizes to uppercase
 * colon-separated format, and deduplicates entries while preserving order.
 */
export function resolveAndroidSha256Fingerprints(env?: WellKnownEnv): string[] {
  const sources = [env?.ANDROID_APP_SHA256, env?.ANDROID_RELEASE_SHA256];
  const fingerprints: string[] = [];
  const seen = new Set<string>();

  for (const raw of sources) {
    if (!raw) continue;
    for (const part of raw.split(/[,;\s]+/)) {
      const normalized = normalizeSha256Fingerprint(part);
      if (normalized && !seen.has(normalized)) {
        seen.add(normalized);
        fingerprints.push(normalized);
      }
    }
  }

  return fingerprints;
}

export function buildAssetLinksPayload(env?: WellKnownEnv): DigitalAssetLinkEntry[] {
  return [
    {
      relation: ['delegate_permission/common.handle_all_urls'],
      target: {
        namespace: 'android_app',
        package_name: GATOLANA_PACKAGE_NAME,
        sha256_cert_fingerprints: resolveAndroidSha256Fingerprints(env),
      },
    },
  ];
}

export function buildHealthPayload(
  env?: WellKnownEnv,
  now: () => Date = () => new Date()
): HealthResponse {
  const hasProKey = Boolean(env?.COINGECKO_API_KEY && env.COINGECKO_API_KEY.trim().length > 0);
  const demoProposerConfigured = Boolean(
    env?.DEMO_PROPOSER_SECRET_KEY && env.DEMO_PROPOSER_SECRET_KEY.trim().length > 0
  );

  return {
    ok: true,
    service: GATOLANA_WORKER_SERVICE,
    version: GATOLANA_WORKER_VERSION,
    clusterDefault: 'devnet',
    marketDataTier: hasProKey ? 'pro' : 'keyless',
    demoProposerConfigured,
    timestampIso: now().toISOString(),
  };
}

function renderLegalPage(params: {
  title: string;
  heading: string;
  updatedIso: string;
  sections: Array<{ title: string; body: string }>;
}): string {
  const sectionsHtml = params.sections
    .map(
      (section) =>
        `<section class="card"><h2>${section.title}</h2><p>${section.body}</p></section>`
    )
    .join('\n');

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>${params.title}</title>
  <style>
    :root {
      --canvas: #F5F7FB;
      --surface: #FFFFFF;
      --text: #111827;
      --muted: #64748B;
      --accent: #2457E6;
      --border: #E2E8F0;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 32px 16px;
      background: var(--canvas);
      color: var(--text);
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      line-height: 1.6;
    }
    main { max-width: 740px; margin: 0 auto; }
    header { margin-bottom: 20px; }
    h1 { margin: 0 0 6px 0; font-size: 28px; letter-spacing: -0.02em; }
    .subtitle { margin: 0; color: var(--muted); font-size: 14px; }
    .card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 14px;
      padding: 18px 20px;
      margin-bottom: 14px;
    }
    h2 { margin: 0 0 8px 0; font-size: 16px; }
    p { margin: 0; color: #334155; font-size: 14px; }
    footer {
      margin-top: 24px;
      font-size: 13px;
      color: var(--muted);
      display: flex;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 12px;
    }
    a { color: var(--accent); text-decoration: none; }
    a:hover { text-decoration: underline; }
  </style>
</head>
<body>
  <main>
    <header>
      <h1>${params.heading}</h1>
      <p class="subtitle">Gatolana (${GATOLANA_PACKAGE_NAME}) · Non-custodial Solana transaction review · Updated ${params.updatedIso}</p>
    </header>
    ${sectionsHtml}
    <footer>
      <span><a href="${DEFAULT_COINGECKO_ATTRIBUTION.url}" rel="noopener noreferrer">${DEFAULT_COINGECKO_ATTRIBUTION.text}</a></span>
      <span><a href="/privacy">Privacy</a> · <a href="/terms">Terms</a> · <a href="/health">Health</a></span>
    </footer>
  </main>
</body>
</html>`;
}

export function createWellKnownRoutes(): Hono<{ Bindings: WellKnownEnv }> {
  const router = new Hono<{ Bindings: WellKnownEnv }>();

  router.get('/health', (c) => {
    c.header('Cache-Control', 'no-store');
    return c.json(buildHealthPayload(c.env));
  });

  router.get('/.well-known/assetlinks.json', (c) => {
    const payload = JSON.stringify(buildAssetLinksPayload(c.env));
    return c.body(payload, 200, {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'public, max-age=300',
    });
  });

  router.get('/favicon.png', async (c) => {
    if (c.env?.ASSETS && typeof c.env.ASSETS.fetch === 'function') {
      try {
        const assetRes = await c.env.ASSETS.fetch(c.req.raw);
        if (assetRes.ok) {
          const headers = new Headers(assetRes.headers);
          if (!headers.get('Content-Type')) {
            headers.set('Content-Type', 'image/png');
          }
          headers.set('Cache-Control', 'public, max-age=86400');
          return new Response(assetRes.body, {
            status: 200,
            headers,
          });
        }
      } catch {
        // Fall through to embedded PNG bytes
      }
    }

    const bytes = getFallbackFaviconBytes();
    return new Response(bytes, {
      status: 200,
      headers: {
        'Content-Type': 'image/png',
        'Content-Length': String(bytes.byteLength),
        'Cache-Control': 'public, max-age=86400',
      },
    });
  });

  router.get('/privacy', (c) => {
    c.header('Cache-Control', 'public, max-age=3600');
    return c.html(
      renderLegalPage({
        title: 'Gatolana Privacy Policy',
        heading: 'Gatolana Privacy Notice',
        updatedIso: '2026-12-14',
        sections: [
          {
            title: 'Non-Custodial Architecture & Zero Private Key Collection',
            body: 'Gatolana never generates, imports, receives, or stores user private keys or seed phrases. Signing is delegated strictly to external Solana wallets through Mobile Wallet Adapter (MWA 2.0 / Seeker Connect).',
          },
          {
            title: 'Independent On-Chain Verification',
            body: 'QR payloads carry only Squads proposal identifiers (multisig PDA, transaction index, and cluster). The Gatolana Android app reads and decodes on-chain accounts directly from Solana RPC to verify asset changes and token permissions before presenting a signing decision.',
          },
          {
            title: 'Backend Proxy & Ephemeral Demo Session Storage',
            body: 'The Gatolana Cloudflare Worker proxies public Solana RPC and CoinGecko market quality lookups without embedding API keys in the APK. Per-session Devnet demo vaults temporarily store public wallet addresses, Devnet Squads PDAs, and rate-limit counters in Worker KV to support recoverable provisioning and abuse protection.',
          },
          {
            title: 'Market Data Attribution',
            body: 'Token prices, liquidity, pool age, volume, and holder quality metrics are sourced via CoinGecko and GeckoTerminal APIs. Data provided by CoinGecko.',
          },
        ],
      })
    );
  });

  router.get('/terms', (c) => {
    c.header('Cache-Control', 'public, max-age=3600');
    return c.html(
      renderLegalPage({
        title: 'Gatolana Terms of Use',
        heading: 'Gatolana Terms of Use',
        updatedIso: '2026-12-14',
        sections: [
          {
            title: 'Informational Review Tool — User Retains Full Signing Responsibility',
            body: 'Gatolana parses Solana transactions, Squads v4 multisig proposals, SPL and Token-2022 mint permissions, and CoinGecko market quality indicators to help you review transactions before signing. Presence of a token on CoinGecko does not imply safety, and missing reference prices are explicitly labeled as unavailable rather than zero.',
          },
          {
            title: 'Solana Devnet Demo Vault Isolation',
            body: 'Demo Vault provisioning endpoints strictly verify the Solana Devnet genesis hash and refuse Mainnet execution. Devnet demonstration tokens have no real monetary value and are labeled separately from Mainnet market reference prices.',
          },
          {
            title: 'Multisig Recovery Guidance',
            body: 'The 2-of-2 Squads v4 demo multisig is structured for clear two-device demonstration (laptop proposer plus Seeker reviewer). For production funds on Mainnet, consider a 2-of-3 configuration with an independent offline recovery key to avoid loss of access if one device is lost.',
          },
          {
            title: 'Third-Party Infrastructure',
            body: 'Gatolana depends on public Solana RPC providers, Squads Protocol v4 programs, and CoinGecko market data services. Service availability and market reference accuracy depend on those upstream networks.',
          },
        ],
      })
    );
  });

  return router;
}

export const wellKnownRoutes = createWellKnownRoutes();
export default wellKnownRoutes;
