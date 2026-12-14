/**
 * Hono sub-router for `/v1/market/*` endpoints.
 *
 * Designed to be mounted in `worker/src/index.ts` via:
 *   `app.route('/v1/market', marketRoutes);`
 *
 * Endpoints (relative to `/v1/market`):
 *   - GET /tokens?mints=<csv>&detailed=<true|1>  (API Contract 3.6, max 30 mints)
 *   - GET /token/:mint                           (Single-token enriched market quality)
 *   - GET /pools/search?query=<term>             (Solana pool search)
 *   - GET /pools/:pool/ohlcv                     (24h hourly OHLCV candles)
 *   - GET /pools/:pool/trades                    (Recent pool trades)
 */

import { Hono } from 'hono';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  type ApiErrorResponse,
  type MarketQualityInfo,
  type MarketTokensResponse,
  type WorkerEnv,
} from '../types';
import { type CacheableEnv } from '../services/cache';
import {
  createMarketDataProvider,
  toContractMarketQuality,
  type EnrichedMarketQualityInfo,
  type MarketDataProvider,
} from '../services/marketDataProvider';

const BASE58_PUBKEY_RE = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
const MAX_MINTS_PER_REQUEST = 30;
const MAX_SEARCH_QUERY_LEN = 100;

export interface MarketRouteDependencies {
  createProvider?: (env: WorkerEnv & CacheableEnv) => MarketDataProvider;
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

function isValidSolanaAddress(value: string): boolean {
  return BASE58_PUBKEY_RE.test(value);
}

function isTruthyQuery(value: string | undefined): boolean {
  if (!value) {
    return false;
  }
  const normalized = value.trim().toLowerCase();
  return normalized === '1' || normalized === 'true';
}

export function createMarketRoutes(
  deps: MarketRouteDependencies = {}
): Hono<{ Bindings: WorkerEnv & CacheableEnv }> {
  const router = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
  const resolveProvider =
    deps.createProvider ?? ((env: WorkerEnv & CacheableEnv) => createMarketDataProvider(env));

  /**
   * GET /v1/market/tokens?mints=mint1,mint2[&detailed=true]
   */
  router.get('/tokens', async (c) => {
    const rawMints = c.req.query('mints');
    if (!rawMints || rawMints.trim().length === 0) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          "Query parameter 'mints' is required (comma-separated Solana mint addresses, max 30).",
          false,
          { field: 'mints' }
        ),
        400
      );
    }

    const parsedMints = Array.from(
      new Set(
        rawMints
          .split(',')
          .map((item) => item.trim())
          .filter((item) => item.length > 0)
      )
    );

    if (parsedMints.length === 0) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          "Query parameter 'mints' must contain at least one valid Solana mint address.",
          false,
          { field: 'mints' }
        ),
        400
      );
    }

    if (parsedMints.length > MAX_MINTS_PER_REQUEST) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          `At most ${MAX_MINTS_PER_REQUEST} mint addresses may be requested at once.`,
          false,
          { field: 'mints', maxAllowed: String(MAX_MINTS_PER_REQUEST) }
        ),
        400
      );
    }

    const invalidMint = parsedMints.find((mint) => !isValidSolanaAddress(mint));
    if (invalidMint) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          'One or more mint addresses are not valid Base58 Solana public keys.',
          false,
          { field: 'mints', invalidMint }
        ),
        400
      );
    }

    const detailed = isTruthyQuery(c.req.query('detailed'));

    try {
      const provider = resolveProvider(c.env ?? {});
      const enriched = await provider.getTokensMarketQuality(parsedMints, {
        includePoolDetails: detailed,
        includeTokenInfo: detailed,
      });

      const anyDegraded = Object.values(enriched).some((entry) => entry.degraded);
      c.header('Cache-Control', anyDegraded ? 'no-store' : 'public, max-age=30');

      if (detailed) {
        return c.json<{
          ok: true;
          tier: 'keyless' | 'pro';
          tokens: Record<string, EnrichedMarketQualityInfo>;
          attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
        }>({
          ok: true,
          tier: provider.tier,
          tokens: enriched,
          attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
        });
      }

      const contractTokens: Record<string, MarketQualityInfo> = {};
      for (const [mint, info] of Object.entries(enriched)) {
        contractTokens[mint] = toContractMarketQuality(info);
      }

      const body: MarketTokensResponse = {
        ok: true,
        tier: provider.tier,
        tokens: contractTokens,
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      };
      return c.json(body);
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Market data service encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  /**
   * GET /v1/market/token/:mint
   */
  router.get('/token/:mint', async (c) => {
    const mint = (c.req.param('mint') ?? '').trim();
    if (!isValidSolanaAddress(mint)) {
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

    try {
      const provider = resolveProvider(c.env ?? {});
      const token = await provider.getTokenMarketQuality(mint);
      c.header('Cache-Control', token.degraded ? 'no-store' : 'public, max-age=30');
      return c.json({
        ok: true as const,
        tier: provider.tier,
        token,
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      });
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Market data service encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  /**
   * GET /v1/market/pools/search?query=<mint_or_symbol>
   */
  router.get('/pools/search', async (c) => {
    const query = (c.req.query('query') ?? '').trim();
    if (query.length === 0 || query.length > MAX_SEARCH_QUERY_LEN) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          `Query parameter 'query' is required and must be 1 to ${MAX_SEARCH_QUERY_LEN} characters.`,
          false,
          { field: 'query' }
        ),
        400
      );
    }

    try {
      const provider = resolveProvider(c.env ?? {});
      const result = await provider.searchPools(query);
      c.header('Cache-Control', result.degraded ? 'no-store' : 'public, max-age=60');
      return c.json({
        ok: true as const,
        ...result,
      });
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Pool search encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  /**
   * GET /v1/market/pools/:pool/ohlcv
   */
  router.get('/pools/:pool/ohlcv', async (c) => {
    const pool = (c.req.param('pool') ?? '').trim();
    if (!isValidSolanaAddress(pool)) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          'Path parameter :pool must be a valid Base58 Solana public key.',
          false,
          { field: 'pool' }
        ),
        400
      );
    }

    try {
      const provider = resolveProvider(c.env ?? {});
      const result = await provider.getPoolOhlcv24h(pool);
      c.header('Cache-Control', result.degraded ? 'no-store' : 'public, max-age=180');
      return c.json({
        ok: true as const,
        ...result,
      });
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Pool OHLCV lookup encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  /**
   * GET /v1/market/pools/:pool/trades
   */
  router.get('/pools/:pool/trades', async (c) => {
    const pool = (c.req.param('pool') ?? '').trim();
    if (!isValidSolanaAddress(pool)) {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          'Path parameter :pool must be a valid Base58 Solana public key.',
          false,
          { field: 'pool' }
        ),
        400
      );
    }

    try {
      const provider = resolveProvider(c.env ?? {});
      const result = await provider.getPoolRecentTrades(pool);
      c.header('Cache-Control', result.degraded ? 'no-store' : 'public, max-age=30');
      return c.json({
        ok: true as const,
        ...result,
      });
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Pool trades lookup encountered an unexpected error.',
          true
        ),
        503
      );
    }
  });

  return router;
}

export const marketRoutes = createMarketRoutes();

export default marketRoutes;
