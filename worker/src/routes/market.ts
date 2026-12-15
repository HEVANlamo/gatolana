/**
 * Hono sub-router for `/v1/market/*` endpoints.
 *
 * Designed to be mounted in `worker/src/index.ts` via:
 *   `app.route('/v1/market', marketRoutes);`
 *
 * Endpoints (relative to `/v1/market`):
 *   - GET /tokens?mints=<csv>&detailed=<true|1>  (API Contract 3.6, max 30 mints)
 *   - GET /token/:mint                           (Single-token enriched market quality)
 *   - GET /resolve-pool?dex=...&pool=... | ?url= (DexScreener / GeckoTerminal pool -> base mint + market quality + permissions)
 *   - GET /pools/search?query=<term>             (Solana pool search)
 *   - GET /pools/:pool/ohlcv                     (24h hourly OHLCV candles)
 *   - GET /pools/:pool/trades                    (Recent pool trades)
 */

import { Hono } from 'hono';
import { PublicKey } from '@solana/web3.js';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type ApiErrorResponse,
  type MarketQualityInfo,
  type MarketTokensResponse,
  type PermissionItem,
  type SolanaCluster,
  type WorkerEnv,
} from '../types';
import { type CacheableEnv } from '../services/cache';
import {
  createMarketDataProvider,
  isValidSolanaAddress,
  parsePoolUrl,
  toContractMarketQuality,
  type EnrichedMarketQualityInfo,
  type MarketDataProvider,
  type SupportedPoolDex,
} from '../services/marketDataProvider';
import {
  DEFAULT_DEVNET_RPC,
  DEFAULT_MAINNET_RPC,
  Web3SolanaRpcAdapter,
  inspectTokenMintAccount,
  type SolanaRpcAdapter,
} from './review';

const MAX_MINTS_PER_REQUEST = 30;
const MAX_SEARCH_QUERY_LEN = 100;
const RPC_MINT_INSPECT_TIMEOUT_MS = 4500;

export interface MarketRouteDependencies {
  createProvider?: (env: WorkerEnv & CacheableEnv) => MarketDataProvider;
  createRpc?: (env: WorkerEnv & CacheableEnv, cluster: SolanaCluster) => SolanaRpcAdapter | null;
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

function isTruthyQuery(value: string | undefined): boolean {
  if (!value) {
    return false;
  }
  const normalized = value.trim().toLowerCase();
  return normalized === '1' || normalized === 'true';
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

async function inspectMintPermissionsSafe(
  rpc: SolanaRpcAdapter | null,
  mint: string,
  timeoutMs = RPC_MINT_INSPECT_TIMEOUT_MS
): Promise<{
  decimals: number | null;
  tokenProgram: 'spl-token' | 'token-2022' | 'unknown';
  existingTokenPermissions: PermissionItem[];
  warnings: string[];
}> {
  if (!rpc) {
    return {
      decimals: null,
      tokenProgram: 'unknown',
      existingTokenPermissions: [],
      warnings: [],
    };
  }

  let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
  try {
    const mintPubkey = new PublicKey(mint);
    const accountInfo = await Promise.race([
      rpc.getAccountInfo(mintPubkey),
      new Promise<never>((_, reject) => {
        timeoutHandle = setTimeout(
          () => reject(new Error('Solana RPC mint permission lookup timed out')),
          timeoutMs
        );
      }),
    ]);
    const inspected = inspectTokenMintAccount(mintPubkey, accountInfo);
    return {
      decimals: inspected.decimals,
      tokenProgram: inspected.tokenProgram,
      existingTokenPermissions: inspected.existingTokenPermissions,
      warnings: inspected.warnings,
    };
  } catch {
    return {
      decimals: null,
      tokenProgram: 'unknown',
      existingTokenPermissions: [],
      warnings: ['On-chain mint permission lookup temporarily unavailable via RPC.'],
    };
  } finally {
    if (timeoutHandle !== undefined) {
      clearTimeout(timeoutHandle);
    }
  }
}

export function createMarketRoutes(
  deps: MarketRouteDependencies = {}
): Hono<{ Bindings: WorkerEnv & CacheableEnv }> {
  const router = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
  const resolveProvider =
    deps.createProvider ?? ((env: WorkerEnv & CacheableEnv) => createMarketDataProvider(env));
  const resolveRpc = deps.createRpc ?? defaultCreateRpc;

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
   * GET /v1/market/resolve-pool?dex=dexscreener|geckoterminal&pool=<address>
   * GET /v1/market/resolve-pool?url=<encoded_dexscreener_or_geckoterminal_url>
   */
  router.get('/resolve-pool', async (c) => {
    const rawUrl = (c.req.query('url') ?? '').trim();
    const rawPool = (c.req.query('pool') ?? '').trim();
    const rawDex = (c.req.query('dex') ?? '').trim().toLowerCase();
    const rawCluster = (c.req.query('cluster') ?? '').trim().toLowerCase();
    const detailed = isTruthyQuery(c.req.query('detailed'));

    let cluster: SolanaCluster = 'mainnet-beta';
    if (rawCluster.length > 0) {
      if (rawCluster === 'mainnet-beta' || rawCluster === 'devnet') {
        cluster = rawCluster;
      } else {
        return c.json(
          errorResponse(
            'INVALID_REQUEST',
            `Unsupported cluster '${rawCluster}'. Expected 'mainnet-beta' or 'devnet'.`,
            false,
            { field: 'cluster' }
          ),
          400
        );
      }
    }

    let dex: SupportedPoolDex;
    let poolAddress: string;

    if (rawUrl.length > 0) {
      const parsed = parsePoolUrl(rawUrl);
      if (!parsed) {
        return c.json(
          errorResponse(
            'INVALID_REQUEST',
            "Query parameter 'url' must be a valid https://dexscreener.com/solana/<pair> or https://geckoterminal.com/solana/pools/<pool> URL.",
            false,
            { field: 'url' }
          ),
          400
        );
      }
      if (rawDex.length > 0 && rawDex !== parsed.dex) {
        return c.json(
          errorResponse(
            'INVALID_REQUEST',
            `Query parameter 'dex=${rawDex}' conflicts with parsed URL host '${parsed.dex}'.`,
            false,
            { field: 'dex' }
          ),
          400
        );
      }
      dex = parsed.dex;
      poolAddress = parsed.poolAddress;
    } else if (rawPool.length > 0) {
      if (!isValidSolanaAddress(rawPool)) {
        return c.json(
          errorResponse(
            'INVALID_REQUEST',
            "Query parameter 'pool' must be a valid Base58 Solana public key.",
            false,
            { field: 'pool' }
          ),
          400
        );
      }
      if (rawDex.length > 0 && rawDex !== 'dexscreener' && rawDex !== 'geckoterminal') {
        return c.json(
          errorResponse(
            'INVALID_REQUEST',
            "Query parameter 'dex' must be either 'dexscreener' or 'geckoterminal'.",
            false,
            { field: 'dex' }
          ),
          400
        );
      }
      dex = (rawDex || 'geckoterminal') as SupportedPoolDex;
      poolAddress = rawPool;
    } else {
      return c.json(
        errorResponse(
          'INVALID_REQUEST',
          "Provide either '?url=<encoded_pool_url>' or '?dex=dexscreener|geckoterminal&pool=<address>'.",
          false,
          { field: 'pool' }
        ),
        400
      );
    }

    try {
      const env = c.env ?? {};
      const provider = resolveProvider(env);
      const resolved = await provider.resolvePoolToToken({
        dex,
        poolAddress,
        includePoolDetails: detailed,
        includeHolderAnalytics: provider.tier === 'pro',
      });

      if (!resolved.found || !resolved.mint || !resolved.marketQuality || !resolved.token) {
        if (resolved.degraded) {
          c.header('Cache-Control', 'no-store');
          return c.json(
            errorResponse(
              'MARKET_DATA_UNAVAILABLE',
              resolved.warnings[0] ?? 'Pool resolution service is temporarily unavailable.',
              true,
              { dex, pool: poolAddress }
            ),
            503
          );
        }
        return c.json(
          errorResponse(
            'NOT_FOUND',
            `Solana pool ${poolAddress} was not found on ${dex}.`,
            false,
            { dex, pool: poolAddress }
          ),
          404
        );
      }

      const rpc = resolveRpc(env, cluster);
      const inspected = await inspectMintPermissionsSafe(rpc, resolved.mint);
      const warnings = [...inspected.warnings, ...resolved.warnings];

      if (resolved.marketQuality.referencePriceUsd === null) {
        warnings.push(PRICE_UNAVAILABLE_MESSAGE);
      }
      if (
        resolved.marketQuality.largestPoolLiquidityUsd !== null &&
        resolved.marketQuality.largestPoolLiquidityUsd < 10_000
      ) {
        warnings.push(
          `Low pool liquidity ($${resolved.marketQuality.largestPoolLiquidityUsd.toFixed(0)} USD).`
        );
      }
      if (resolved.marketQuality.poolAgeDays !== null && resolved.marketQuality.poolAgeDays < 7) {
        warnings.push(
          `Newly created pool (${resolved.marketQuality.poolAgeDays.toFixed(1)} days old).`
        );
      }

      c.header('Cache-Control', resolved.degraded ? 'no-store' : 'public, max-age=30');
      return c.json({
        ok: true as const,
        dex: resolved.dex,
        poolAddress: resolved.poolAddress,
        resolvedBy: resolved.resolvedBy,
        cached: resolved.cached,
        mint: resolved.mint,
        symbol: resolved.symbol,
        name: resolved.name,
        quoteMint: resolved.quoteMint,
        quoteSymbol: resolved.quoteSymbol,
        poolName: resolved.poolName,
        cluster,
        tier: resolved.tier,
        decimals: inspected.decimals,
        tokenProgram: inspected.tokenProgram,
        existingTokenPermissions: inspected.existingTokenPermissions,
        marketQuality: {
          ...resolved.marketQuality,
          attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
        },
        token: resolved.token,
        warnings: Array.from(new Set(warnings)),
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      });
    } catch {
      return c.json(
        errorResponse(
          'MARKET_DATA_UNAVAILABLE',
          'Pool resolution encountered an unexpected error.',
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
