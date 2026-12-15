/**
 * Gatolana Cloudflare Worker entrypoint.
 *
 * Wires together:
 *   - Well-known & legal routes:  /health, /.well-known/assetlinks.json, /privacy, /terms
 *   - Market Data routes (Agent 3): /v1/market/*
 *   - Demo Vault routes (Agent 4):  /v1/demo/*
 *   - Review routes (Agent 4):      /v1/review/*
 *   - Proposal routes (Agent 4):    /v1/proposal/*
 *   - Seeker routes (Agent 4):      /v1/seeker/*
 *   - Guard routes (v2.1):          /v1/guard/*
 */

import { Hono } from 'hono';
import { cors } from 'hono/cors';
import type { ApiErrorResponse, WorkerEnv } from './types';
import type { CacheableEnv } from './services/cache';
import { marketRoutes } from './routes/market';
import { wellKnownRoutes, type WellKnownEnv } from './routes/wellKnown';
import { demoRoutes, type DemoWorkerEnv } from './routes/demo';
import { guardRoutes } from './routes/guard';
import {
  proposalRoutes,
  reviewRoutes,
  seekerRoutes,
  type ReviewWorkerEnv,
} from './routes/review';

export type AppBindings = WorkerEnv &
  CacheableEnv &
  WellKnownEnv &
  DemoWorkerEnv &
  ReviewWorkerEnv & {
    ASSETS?: {
      fetch: typeof fetch;
    };
  };

export function createApp(): Hono<{ Bindings: AppBindings }> {
  const app = new Hono<{ Bindings: AppBindings }>();

  app.use(
    '*',
    cors({
      origin: '*',
      allowMethods: ['GET', 'POST', 'OPTIONS'],
      allowHeaders: ['Content-Type', 'Authorization'],
      maxAge: 86400,
    })
  );

  // Well-known, health, and legal pages
  app.route('/', wellKnownRoutes);

  // CoinGecko / GeckoTerminal Market Quality proxy (Agent 3)
  app.route('/v1/market', marketRoutes);

  // Per-Session Devnet Demo Vault (Agent 4)
  app.route('/v1/demo', demoRoutes);

  // Proposal & Token Review, Unsigned Vote Builder, Seeker SGT/SKR (Agent 4)
  app.route('/v1/review', reviewRoutes);
  app.route('/v1/proposal', proposalRoutes);
  app.route('/v1/seeker', seekerRoutes);

  // Privacy-first Hostname-Only Domain, Address & Token Identity Guard (v2.1)
  app.route('/v1/guard', guardRoutes);

  app.notFound((c) => {
    const body: ApiErrorResponse = {
      ok: false,
      error: {
        code: 'NOT_FOUND',
        message: `Route ${c.req.method} ${c.req.path} not found.`,
        retryable: false,
      },
    };
    return c.json(body, 404);
  });

  app.onError((err, c) => {
    const body: ApiErrorResponse = {
      ok: false,
      error: {
        code: 'INTERNAL_ERROR',
        message: err instanceof Error ? err.message : 'Unexpected worker error.',
        retryable: true,
      },
    };
    return c.json(body, 500);
  });

  return app;
}

export const app = createApp();

export default app;
