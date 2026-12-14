import { Hono } from 'hono';
import { cors } from 'hono/cors';
import type { ApiErrorResponse, HealthResponse, WorkerEnv } from './types';

export const app = new Hono<{ Bindings: WorkerEnv }>();

app.use('*', cors());

function notImplemented(endpoint: string): ApiErrorResponse {
  return {
    ok: false,
    error: {
      code: 'NOT_IMPLEMENTED',
      message: `${endpoint} is scaffolded in Wave 0 and implemented in Wave 1.`,
      retryable: false,
    },
  };
}

app.get('/health', (c) => {
  const hasProKey = Boolean(c.env?.COINGECKO_API_KEY && c.env.COINGECKO_API_KEY.trim().length > 0);
  const body: HealthResponse = {
    ok: true,
    service: 'gatolana-worker',
    version: '0.1.0',
    clusterDefault: 'devnet',
    marketDataTier: hasProKey ? 'pro' : 'keyless',
    demoProposerConfigured: Boolean(
      c.env?.DEMO_PROPOSER_SECRET_KEY && c.env.DEMO_PROPOSER_SECRET_KEY.trim().length > 0
    ),
    timestampIso: new Date().toISOString(),
  };
  return c.json(body);
});

app.get('/.well-known/assetlinks.json', (c) => {
  const sha256 = c.env?.ANDROID_RELEASE_SHA256?.trim();
  const fingerprints = sha256 ? [sha256] : [];
  return c.json([
    {
      relation: ['delegate_permission/common.handle_all_urls'],
      target: {
        namespace: 'android_app',
        package_name: 'app.gatolana.mobile',
        sha256_cert_fingerprints: fingerprints,
      },
    },
  ]);
});

app.get('/privacy', (c) => {
  return c.html(
    '<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Gatolana Privacy</title></head><body><h1>Gatolana Privacy Notice</h1><p>Gatolana is a non-custodial Solana transaction review app. Private keys remain in your wallet (MWA / Seeker Connect). Market data is provided by CoinGecko.</p></body></html>'
  );
});

app.get('/terms', (c) => {
  return c.html(
    '<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Gatolana Terms</title></head><body><h1>Gatolana Terms of Use</h1><p>Gatolana verifies transactions before signing and provides Devnet demonstration vaults for testing. Always review on-chain details before approving any transaction.</p></body></html>'
  );
});

app.post('/v1/demo/session', (c) => c.json(notImplemented('POST /v1/demo/session'), 501));
app.get('/v1/demo/status/:sessionId', (c) =>
  c.json(notImplemented('GET /v1/demo/status/:sessionId'), 501)
);
app.get('/v1/review/token/:mint', (c) =>
  c.json(notImplemented('GET /v1/review/token/:mint'), 501)
);
app.post('/v1/review/proposal', (c) =>
  c.json(notImplemented('POST /v1/review/proposal'), 501)
);
app.get('/v1/market/tokens', (c) =>
  c.json(notImplemented('GET /v1/market/tokens'), 501)
);
app.post('/v1/proposal/build-vote', (c) =>
  c.json(notImplemented('POST /v1/proposal/build-vote'), 501)
);
app.get('/v1/seeker/verify', (c) =>
  c.json(notImplemented('GET /v1/seeker/verify'), 501)
);

export default app;
