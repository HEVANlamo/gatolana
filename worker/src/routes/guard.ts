/**
 * Hono sub-router for `/v1/guard/*` privacy-first guard endpoints (Gatolana v2.1).
 *
 * Mounted in `worker/src/index.ts` via:
 *   `app.route('/v1/guard', guardRoutes);`
 *
 * Endpoints:
 *   - GET  /v1/guard/domain?host=<hostname>
 *   - POST /v1/guard/domain                   (JSON body `{ host: "<hostname>" }`)
 *   - GET  /v1/guard/address/:address?cluster=mainnet-beta|devnet
 *   - GET  /v1/guard/token-identity/:mint[?symbol=...&name=...&cluster=mainnet-beta]
 *
 * Privacy contract:
 *   Full URLs (`://`), paths (`/`), queries (`?`), fragments (`#`), or `url` fields
 *   are rejected with HTTP `400 PRIVACY_HOST_ONLY` and are NEVER logged or echoed.
 */

import { Hono } from 'hono';
import type { ApiErrorResponse, SolanaCluster, WorkerEnv } from '../types';
import type { CacheableEnv } from '../services/cache';
import {
  createMarketDataProvider,
  isValidSolanaAddress,
  type MarketDataProvider,
} from '../services/marketDataProvider';
import {
  DEFAULT_DEVNET_RPC,
  DEFAULT_MAINNET_RPC,
  Web3SolanaRpcAdapter,
  type SolanaRpcAdapter,
} from './review';
import {
  DomainGuardError,
  PRIVACY_HOST_ONLY_MESSAGE,
  evaluateDomainGuard,
} from '../services/domainGuard';
import {
  inspectAddressGuard,
  inspectTokenIdentity,
} from '../services/addressGuard';

export interface GuardRouteDependencies {
  createProvider?: (env: WorkerEnv & CacheableEnv) => MarketDataProvider;
  createRpc?: (env: WorkerEnv & CacheableEnv, cluster: SolanaCluster) => SolanaRpcAdapter | null;
  now?: () => Date;
}

function errorResponse(
  code: string,
  message: string,
  retryable: boolean,
  details?: Record<string, string>
): ApiErrorResponse {
  return {
    ok: false,
    error: {
      code,
      message,
      retryable,
      ...(details ? { details } : {}),
    },
  };
}

function defaultCreateRpc(
  env: WorkerEnv & CacheableEnv,
  cluster: SolanaCluster
): SolanaRpcAdapter {
  const rpcUrl =
    cluster === 'devnet'
      ? env.SOLANA_DEVNET_RPC_SECRET_URL?.trim() ||
        env.SOLANA_DEVNET_RPC_URL?.trim() ||
        DEFAULT_DEVNET_RPC
      : env.SOLANA_MAINNET_RPC_SECRET_URL?.trim() ||
        env.SOLANA_MAINNET_RPC_URL?.trim() ||
        DEFAULT_MAINNET_RPC;
  return new Web3SolanaRpcAdapter(rpcUrl);
}

function parseClusterQuery(raw: string | undefined): SolanaCluster | null {
  if (!raw || raw.trim().length === 0) {
    return 'mainnet-beta';
  }
  const normalized = raw.trim().toLowerCase();
  if (normalized === 'mainnet-beta' || normalized === 'devnet') {
    return normalized;
  }
  return null;
}

/**
 * Extracts raw query parameter value without losing unencoded `?` characters
 * and checks for forbidden `url` / `path` / `query` parameters.
 */
function hasForbiddenUrlQueryParams(requestUrl: string): boolean {
  try {
    const parsed = new URL(requestUrl);
    if (
      parsed.searchParams.has('url') ||
      parsed.searchParams.has('fullUrl') ||
      parsed.searchParams.has('path') ||
      parsed.searchParams.has('query')
    ) {
      return true;
    }
    // Check raw query string for unencoded nested `?` or `://` or `/` inside `host=`
    const rawSearch = parsed.search.startsWith('?') ? parsed.search.slice(1) : parsed.search;
    for (const part of rawSearch.split('&')) {
      const eq = part.indexOf('=');
      if (eq === -1) continue;
      const key = part.slice(0, eq).toLowerCase();
      const rawVal = part.slice(eq + 1);
      if (key === 'host') {
        if (
          rawVal.includes('://') ||
          rawVal.includes('/') ||
          rawVal.includes('?') ||
          /%(?:2f|3f|3a|23|40|5c)/i.test(rawVal)
        ) {
          return true;
        }
      }
    }
    return false;
  } catch {
    return false;
  }
}

export function createGuardRoutes(
  deps: GuardRouteDependencies = {}
): Hono<{ Bindings: WorkerEnv & CacheableEnv }> {
  const router = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
  const resolveProvider =
    deps.createProvider ?? ((env: WorkerEnv & CacheableEnv) => createMarketDataProvider(env));
  const resolveRpc = deps.createRpc ?? defaultCreateRpc;
  const now = deps.now ?? (() => new Date());

  /**
   * GET /v1/guard/domain?host=<hostname>
   */
  router.get('/domain', (c) => {
    if (hasForbiddenUrlQueryParams(c.req.url)) {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse('PRIVACY_HOST_ONLY', PRIVACY_HOST_ONLY_MESSAGE, false),
        400
      );
    }

    const rawHost = c.req.query('host');
    try {
      const result = evaluateDomainGuard(rawHost, now);
      c.header('Cache-Control', 'public, max-age=300');
      return c.json(result, 200);
    } catch (err) {
      c.header('Cache-Control', 'no-store');
      if (err instanceof DomainGuardError) {
        return c.json(errorResponse(err.code, err.message, false), 400);
      }
      return c.json(
        errorResponse('INVALID_REQUEST', 'Invalid hostname parameter.', false),
        400
      );
    }
  });

  /**
   * POST /v1/guard/domain
   * Body: { "host": "<hostname>" }
   */
  router.post('/domain', async (c) => {
    c.header('Cache-Control', 'no-store');

    let payload: unknown;
    try {
      payload = await c.req.json();
    } catch {
      return c.json(
        errorResponse('INVALID_REQUEST', 'Request body must be valid JSON with a "host" string.', false),
        400
      );
    }

    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
      return c.json(
        errorResponse('INVALID_REQUEST', 'Request body must be a JSON object with a "host" string.', false),
        400
      );
    }

    const body = payload as Record<string, unknown>;
    if ('url' in body || 'fullUrl' in body || 'path' in body || 'query' in body) {
      return c.json(
        errorResponse('PRIVACY_HOST_ONLY', PRIVACY_HOST_ONLY_MESSAGE, false),
        400
      );
    }

    try {
      const result = evaluateDomainGuard(body.host, now);
      return c.json(result, 200);
    } catch (err) {
      if (err instanceof DomainGuardError) {
        return c.json(errorResponse(err.code, err.message, false), 400);
      }
      return c.json(
        errorResponse('INVALID_REQUEST', 'Invalid hostname payload.', false),
        400
      );
    }
  });

  /**
   * GET /v1/guard/address/:address?cluster=mainnet-beta|devnet
   */
  router.get('/address/:address', async (c) => {
    const address = (c.req.param('address') ?? '').trim();
    if (!isValidSolanaAddress(address)) {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          'Path parameter :address must be a valid Base58 Solana public key.',
          false,
          { field: 'address' }
        ),
        400
      );
    }

    const cluster = parseClusterQuery(c.req.query('cluster'));
    if (!cluster) {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          "Unsupported cluster. Expected 'mainnet-beta' or 'devnet'.",
          false,
          { field: 'cluster' }
        ),
        400
      );
    }

    try {
      const env = c.env ?? {};
      const provider = resolveProvider(env);
      const rpc = resolveRpc(env, cluster);
      const result = await inspectAddressGuard({
        address,
        cluster,
        provider,
        rpc,
        now,
      });
      c.header('Cache-Control', 'public, max-age=30');
      return c.json(result, 200);
    } catch {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'GUARD_UNAVAILABLE',
          'Address inspection encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  /**
   * GET /v1/guard/token-identity/:mint[?symbol=...&name=...&cluster=mainnet-beta]
   */
  router.get('/token-identity/:mint', async (c) => {
    const mint = (c.req.param('mint') ?? '').trim();
    if (!isValidSolanaAddress(mint)) {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          'Path parameter :mint must be a valid Base58 Solana public key.',
          false,
          { field: 'mint' }
        ),
        400
      );
    }

    const cluster = parseClusterQuery(c.req.query('cluster'));
    if (!cluster) {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          "Unsupported cluster. Expected 'mainnet-beta' or 'devnet'.",
          false,
          { field: 'cluster' }
        ),
        400
      );
    }

    const claimedSymbol = c.req.query('symbol');
    const claimedName = c.req.query('name');

    try {
      const env = c.env ?? {};
      const provider = resolveProvider(env);
      const result = await inspectTokenIdentity({
        mint,
        claimedSymbol,
        claimedName,
        cluster,
        provider,
        now,
      });
      c.header('Cache-Control', 'public, max-age=30');
      return c.json(result, 200);
    } catch {
      c.header('Cache-Control', 'no-store');
      return c.json(
        errorResponse(
          'GUARD_UNAVAILABLE',
          'Token identity inspection encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  return router;
}

export const guardRoutes = createGuardRoutes();

export default guardRoutes;
