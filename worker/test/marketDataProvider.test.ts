import { describe, expect, it, vi } from 'vitest';
import { Buffer } from 'node:buffer';
import { Hono } from 'hono';
import { PublicKey } from '@solana/web3.js';
import { MintLayout, TOKEN_PROGRAM_ID } from '@solana/spl-token';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type MarketQualityInfo,
  type MarketTokensResponse,
  type PermissionItem,
  type WorkerEnv,
} from '../src/types';
import { MarketCache, type CacheableEnv, type MarketKvNamespace } from '../src/services/cache';
import {
  MarketDataProvider,
  parsePoolUrl,
  toContractMarketQuality,
  type EnrichedMarketQualityInfo,
} from '../src/services/marketDataProvider';
import { createMarketRoutes } from '../src/routes/market';
import {
  createWellKnownRoutes,
  normalizeSha256Fingerprint,
  type WellKnownEnv,
} from '../src/routes/wellKnown';
import type { SolanaRpcAdapter } from '../src/routes/review';

const SOL_MINT = 'So11111111111111111111111111111111111111112';
const USDC_MINT = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v';
const BONK_MINT = 'DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263';
const DEVNET_TRAP_MINT = 'AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5';
const POOL_SOL_USDC_BIG = '58oQChx4yWmvKdwLLZzBi4ChoCc2fqCUWBkwMihLYQo2';
const POOL_SOL_USDC_SMALL = '7qbRF6YsyGuLUVs6Y1q64bdVrfe4ZcUUz1JRdoVNUJnm';

const FIXED_NOW_MS = Date.parse('2026-12-14T17:00:00.000Z');
const POOL_CREATED_ISO = '2026-12-04T17:00:00.000Z'; // Exactly 240 hours / 10 days before FIXED_NOW_MS

function jsonResponse(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      'Content-Type': 'application/json',
      ...headers,
    },
  });
}

function createMockEdgeCache(): {
  cache: Cache;
  store: Map<string, string>;
  matchCalls: string[];
  putCalls: string[];
} {
  const store = new Map<string, string>();
  const matchCalls: string[] = [];
  const putCalls: string[] = [];

  const cache = {
    async match(request: RequestInfo | URL): Promise<Response | undefined> {
      const key = typeof request === 'string' ? request : request instanceof URL ? request.href : request.url;
      matchCalls.push(key);
      const raw = store.get(key);
      if (raw === undefined) {
        return undefined;
      }
      return new Response(raw, {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    },
    async put(request: RequestInfo | URL, response: Response): Promise<void> {
      const key = typeof request === 'string' ? request : request instanceof URL ? request.href : request.url;
      putCalls.push(key);
      const text = await response.clone().text();
      store.set(key, text);
    },
    async delete(request: RequestInfo | URL): Promise<boolean> {
      const key = typeof request === 'string' ? request : request instanceof URL ? request.href : request.url;
      return store.delete(key);
    },
  } as unknown as Cache;

  return { cache, store, matchCalls, putCalls };
}

function createMockKv(): {
  kv: MarketKvNamespace;
  store: Map<string, string>;
  getCalls: string[];
  putCalls: Array<{ key: string; ttl?: number }>;
} {
  const store = new Map<string, string>();
  const getCalls: string[] = [];
  const putCalls: Array<{ key: string; ttl?: number }> = [];

  const kv: MarketKvNamespace = {
    async get(key: string): Promise<string | null> {
      getCalls.push(key);
      return store.get(key) ?? null;
    },
    async put(key: string, value: string, options?: { expirationTtl?: number }): Promise<void> {
      putCalls.push({ key, ttl: options?.expirationTtl });
      store.set(key, value);
    },
  };

  return { kv, store, getCalls, putCalls };
}

function createSolMultiPayload() {
  return {
    data: [
      {
        id: `solana_${SOL_MINT}`,
        type: 'token',
        attributes: {
          address: SOL_MINT,
          name: 'Wrapped SOL',
          symbol: 'SOL',
          price_usd: '181.90',
          total_reserve_in_usd: '400000000',
          volume_usd: { h24: '950000000.5' },
        },
        relationships: {
          top_pools: {
            data: [
              { id: `solana_${POOL_SOL_USDC_SMALL}`, type: 'pool' },
              { id: `solana_${POOL_SOL_USDC_BIG}`, type: 'pool' },
            ],
          },
        },
      },
    ],
    included: [
      {
        id: `solana_${POOL_SOL_USDC_SMALL}`,
        type: 'pool',
        attributes: {
          address: POOL_SOL_USDC_SMALL,
          name: 'SOL / USDC (Small)',
          pool_created_at: '2026-12-13T17:00:00.000Z',
          reserve_in_usd: '4500000',
          price_change_percentage: { h24: '1.1' },
          volume_usd: { h24: '12000000' },
          transactions: { h24: { buys: 500, sells: 400 } },
        },
      },
      {
        id: `solana_${POOL_SOL_USDC_BIG}`,
        type: 'pool',
        attributes: {
          address: POOL_SOL_USDC_BIG,
          name: 'SOL / USDC (Primary)',
          pool_created_at: POOL_CREATED_ISO,
          reserve_in_usd: '82500000.25',
          price_change_percentage: { h24: '3.25' },
          volume_usd: { h24: '310000000' },
          transactions: { h24: { buys: 42000, sells: 38500 } },
        },
      },
    ],
  };
}

function createTokenInfoPayload(mint: string, symbol: string, name: string, coinId: string | null) {
  return {
    data: {
      id: `solana_${mint}`,
      type: 'token',
      attributes: {
        address: mint,
        symbol,
        name,
        coingecko_coin_id: coinId,
      },
    },
  };
}

function createOhlcvPayload() {
  return {
    data: {
      attributes: {
        // Unsorted (newest first like GeckoTerminal) to verify ascending sort
        ohlcv_list: [
          [1797264000, 181.0, 183.0, 180.5, 182.45, 5100000],
          [1797260400, 179.5, 181.5, 179.0, 181.0, 4800000],
        ],
      },
    },
  };
}

function createTradesPayload() {
  return {
    data: [
      {
        attributes: {
          tx_hash: '5xTradeHash11111111111111111111111111111111',
          block_timestamp: '2026-12-14T16:55:00Z',
          kind: 'buy',
          volume_in_usd: '1824.50',
          price_from_in_usd: '1.0',
          price_to_in_usd: '182.45',
          from_token_amount: '1824.5',
          to_token_amount: '10',
        },
      },
      {
        attributes: {
          tx_hash: '5xTradeHash22222222222222222222222222222222',
          block_timestamp: '2026-12-14T16:54:00Z',
          kind: 'sell',
          volume_in_usd: '912.25',
          price_from_in_usd: '182.45',
          price_to_in_usd: '1.0',
          from_token_amount: '5',
          to_token_amount: '912.25',
        },
      },
    ],
  };
}

describe('MarketDataProvider — Keyless vs Pro/Analyst routing', () => {
  it('defaults to keyless mode (CoinGecko Public + GeckoTerminal Public) with no API key header', async () => {
    const requests: Array<{ url: string; headers: Record<string, string> }> = [];

    const mockFetch: typeof fetch = async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      requests.push({ url, headers });

      if (url.startsWith('https://api.coingecko.com/api/v3/simple/price')) {
        return jsonResponse({
          solana: { usd: 182.45, usd_24h_vol: 3400000000, usd_24h_change: 4.12 },
        });
      }
      if (url.startsWith('https://api.geckoterminal.com/api/v2/networks/solana/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      if (url.startsWith(`https://api.geckoterminal.com/api/v2/networks/solana/tokens/${SOL_MINT}/info`)) {
        return jsonResponse(createTokenInfoPayload(SOL_MINT, 'SOL', 'Solana', 'solana'));
      }
      if (url.startsWith(`https://api.geckoterminal.com/api/v2/networks/solana/pools/${POOL_SOL_USDC_BIG}/ohlcv/hour`)) {
        return jsonResponse(createOhlcvPayload());
      }
      if (url.startsWith(`https://api.geckoterminal.com/api/v2/networks/solana/pools/${POOL_SOL_USDC_BIG}/trades`)) {
        return jsonResponse(createTradesPayload());
      }
      throw new Error(`Unexpected keyless URL: ${url}`);
    };

    const provider = new MarketDataProvider(
      { COINGECKO_API_KEY: '   ', COINGECKO_API_TIER: 'keyless' },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    expect(provider.tier).toBe('keyless');
    const result = await provider.getTokenMarketQuality(SOL_MINT);

    expect(result.dataTier).toBe('keyless');
    expect(result.referencePriceUsd).toBe(182.45);
    expect(result.priceUnavailableReason).toBeNull();
    expect(result.priceStatusMessage).toBe('CoinGecko reference price');
    expect(result.priceChange24hPct).toBe(4.12);
    expect(result.largestPoolAddress).toBe(POOL_SOL_USDC_BIG);
    expect(result.largestPoolLiquidityUsd).toBe(82500000.25);
    expect(result.poolAgeHours).toBe(240);
    expect(result.poolAgeDays).toBe(10);
    expect(result.poolCreatedAtIso).toBe(POOL_CREATED_ISO);
    expect(result.volume24hUsd).toBe(950000000.5);
    expect(result.recentTradeCount24h).toBe(80500);
    expect(result.top10HolderSharePct).toBeNull();
    expect(result.holdersChart).toEqual([]);
    expect(result.ohlcv24h).toHaveLength(2);
    expect(result.ohlcv24h[0]?.timestampSec).toBeLessThan(result.ohlcv24h[1]!.timestampSec);
    expect(result.recentTrades).toHaveLength(2);
    expect(result.recentTrades[0]?.kind).toBe('buy');
    expect(result.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(result.sourceCluster).toBe('mainnet-beta');
    expect(result.degraded).toBe(false);

    // Ensure NO pro endpoints or API key headers were sent
    expect(requests.length).toBe(5);
    for (const req of requests) {
      expect(req.url).not.toContain('pro-api.coingecko.com');
      expect(req.url).not.toContain('/top_holders');
      expect(req.url).not.toContain('/holders_chart');
      expect(req.headers['x-cg-pro-api-key']).toBeUndefined();
    }
  });

  it('automatically switches to Pro/Analyst mode when COINGECKO_API_KEY is set, routing all calls to pro-api.coingecko.com with top_holders & holders_chart', async () => {
    const syntheticTestKey = 'CG-TEST-SYNTHETIC-UNIT-KEY';
    const requests: Array<{ url: string; headers: Record<string, string> }> = [];

    const mockFetch: typeof fetch = async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      requests.push({ url, headers });

      if (url.startsWith('https://pro-api.coingecko.com/api/v3/simple/price')) {
        return jsonResponse({
          solana: { usd: 183.1, usd_24h_vol: 3500000000, usd_24h_change: 4.5 },
        });
      }
      if (url.startsWith('https://pro-api.coingecko.com/api/v3/onchain/networks/solana/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/tokens/${SOL_MINT}/info`)) {
        return jsonResponse(createTokenInfoPayload(SOL_MINT, 'SOL', 'Solana', 'solana'));
      }
      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/pools/${POOL_SOL_USDC_BIG}/ohlcv/hour`)) {
        return jsonResponse(createOhlcvPayload());
      }
      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/pools/${POOL_SOL_USDC_BIG}/trades`)) {
        return jsonResponse(createTradesPayload());
      }
      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/tokens/${SOL_MINT}/top_holders`)) {
        return jsonResponse({
          data: {
            attributes: {
              holders: [
                { percentage: '10.25' },
                { percentage: '8.50' },
                { percentage: '6.10' },
                { percentage: '4.15' },
              ],
            },
          },
        });
      }
      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/tokens/${SOL_MINT}/holders_chart`)) {
        return jsonResponse({
          data: {
            attributes: {
              token_holders_list: [
                [1797200000, '125000'],
                [1797100000, '124100'],
              ],
            },
          },
        });
      }
      throw new Error(`Unexpected Pro URL: ${url}`);
    };

    const edge = createMockEdgeCache();
    // Even if COINGECKO_API_TIER var is still 'keyless', setting COINGECKO_API_KEY auto-upgrades!
    const provider = new MarketDataProvider(
      { COINGECKO_API_KEY: syntheticTestKey, COINGECKO_API_TIER: 'keyless' },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ edgeCache: edge.cache, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    expect(provider.tier).toBe('pro');
    const result = await provider.getTokenMarketQuality(SOL_MINT);

    expect(result.dataTier).toBe('pro');
    expect(result.referencePriceUsd).toBe(183.1);
    expect(result.priceStatusMessage).toBe('CoinGecko Pro reference price');
    expect(result.priceUnavailableReason).toBeNull();
    expect(result.top10HolderSharePct).toBe(29);
    expect(result.holdersChart).toEqual([
      { timestampSec: 1797100000, holderCount: 124100 },
      { timestampSec: 1797200000, holderCount: 125000 },
    ]);
    expect(result.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);

    // Every single upstream request must hit pro-api.coingecko.com with x-cg-pro-api-key
    expect(requests.length).toBe(7);
    for (const req of requests) {
      expect(req.url).toContain('https://pro-api.coingecko.com/api/v3/');
      expect(req.headers['x-cg-pro-api-key']).toBe(syntheticTestKey);
    }

    // Secret must never appear in cache keys or serialized result
    expect(JSON.stringify(result)).not.toContain(syntheticTestKey);
    for (const key of edge.putCalls) {
      expect(key).not.toContain(syntheticTestKey);
    }
  });
});

describe('MarketDataProvider — Missing-price honesty (never $0.00)', () => {
  it('returns referencePriceUsd=null and exact PRICE_UNAVAILABLE_MESSAGE for untracked Devnet mints', async () => {
    const mockFetch: typeof fetch = async () => jsonResponse({ data: [], included: [] });

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const result = await provider.getTokenMarketQuality(DEVNET_TRAP_MINT);
    expect(result.referencePriceUsd).toBeNull();
    expect(result.referencePriceUsd).not.toBe(0);
    expect(result.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(result.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(result.largestPoolLiquidityUsd).toBeNull();
    expect(result.poolAgeHours).toBeNull();
    expect(result.poolAgeDays).toBeNull();
    expect(result.volume24hUsd).toBeNull();
    expect(result.degraded).toBe(false);
    expect(result.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);

    const contract = toContractMarketQuality(result);
    expect(contract.referencePriceUsd).toBeNull();
    expect(contract.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(Object.keys(contract).sort()).toEqual([
      'attribution',
      'dataTier',
      'fetchedAtIso',
      'largestPoolLiquidityUsd',
      'mint',
      'name',
      'poolAgeDays',
      'poolCreatedAtIso',
      'priceChange24hPct',
      'priceStatusMessage',
      'recentTradeCount24h',
      'referencePriceUsd',
      'sourceCluster',
      'symbol',
      'top10HolderSharePct',
      'volume24hUsd',
    ]);
  });

  it('coerces zero, empty, or non-finite upstream prices to null (never $0.00)', async () => {
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'ZERO',
                name: 'Unpriced Token',
                price_usd: '0',
                total_reserve_in_usd: '1200',
                volume_usd: { h24: '0' },
              },
            },
          ],
          included: [],
        });
      }
      return jsonResponse({ data: [] });
    };

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const batch = await provider.getTokensMarketQuality([BONK_MINT]);
    const entry = batch[BONK_MINT]!;
    expect(entry.referencePriceUsd).toBeNull();
    expect(entry.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(entry.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(entry.largestPoolLiquidityUsd).toBe(1200);
  });
});

describe('MarketDataProvider — Edge cache, KV fallback & cache hits', () => {
  it('serves subsequent requests from edge cache (caches.default) and KV fallback without duplicate upstream fetches', async () => {
    let fetchCount = 0;
    const mockFetch: typeof fetch = async (input) => {
      fetchCount++;
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 185.0, usd_24h_vol: 1000, usd_24h_change: 1.5 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      return jsonResponse({ data: [] });
    };

    const edge = createMockEdgeCache();
    const kvMock = createMockKv();

    // 1. Cold fetch populates memory, edge cache, and KV
    const provider1 = new MarketDataProvider(
      { MARKET_CACHE_KV: kvMock.kv },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ edgeCache: edge.cache, kv: kvMock.kv, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const first = await provider1.getTokensMarketQuality([SOL_MINT]);
    expect(first[SOL_MINT]?.referencePriceUsd).toBe(185.0);
    expect(fetchCount).toBe(2); // simple/price + tokens/multi
    expect(edge.putCalls.length).toBeGreaterThanOrEqual(2);
    expect(kvMock.putCalls.length).toBeGreaterThanOrEqual(2);

    // 2. Same isolate memory hit -> 0 new upstream calls
    const second = await provider1.getTokensMarketQuality([SOL_MINT]);
    expect(second[SOL_MINT]?.referencePriceUsd).toBe(185.0);
    expect(fetchCount).toBe(2);

    // 3. New isolate with empty memory, warm edge cache -> 0 new upstream calls
    const provider2 = new MarketDataProvider(
      { MARKET_CACHE_KV: kvMock.kv },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ edgeCache: edge.cache, kv: kvMock.kv, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const third = await provider2.getTokensMarketQuality([SOL_MINT]);
    expect(third[SOL_MINT]?.referencePriceUsd).toBe(185.0);
    expect(fetchCount).toBe(2);

    // 4. New isolate with empty memory + empty edge cache, warm KV -> serves from KV with 0 upstream calls
    const emptyEdge = createMockEdgeCache();
    const provider3 = new MarketDataProvider(
      { MARKET_CACHE_KV: kvMock.kv },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ edgeCache: emptyEdge.cache, kv: kvMock.kv, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const fourth = await provider3.getTokensMarketQuality([SOL_MINT]);
    expect(fourth[SOL_MINT]?.referencePriceUsd).toBe(185.0);
    expect(fetchCount).toBe(2);
    expect(kvMock.getCalls.length).toBeGreaterThanOrEqual(2);
  });

  it('survives throwing edgeCache and KV implementations without failing requests', async () => {
    const brokenEdge = {
      async match() {
        throw new Error('Edge cache down');
      },
      async put() {
        throw new Error('Edge cache write failed');
      },
    } as unknown as Cache;

    const brokenKv: MarketKvNamespace = {
      async get() {
        throw new Error('KV read quota exceeded');
      },
      async put() {
        throw new Error('KV write quota exceeded');
      },
    };

    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ 'usd-coin': { usd: 1.0, usd_24h_vol: 5000000, usd_24h_change: 0.01 } });
      }
      return jsonResponse({ data: [], included: [] });
    };

    const provider = new MarketDataProvider(
      { MARKET_CACHE_KV: brokenKv },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ edgeCache: brokenEdge, kv: brokenKv, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        sleep: async () => {},
      }
    );

    const res = await provider.getTokensMarketQuality([USDC_MINT]);
    expect(res[USDC_MINT]?.referencePriceUsd).toBe(1.0);
    expect(res[USDC_MINT]?.degraded).toBe(false);
  });
});

describe('MarketDataProvider — Rate-limit backoff, timeout & graceful degradation', () => {
  it('retries HTTP 429 with Retry-After backoff and succeeds on recovery', async () => {
    const sleepCalls: number[] = [];
    let attempts = 0;

    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/tokens/multi/')) {
        attempts++;
        if (attempts === 1) {
          return new Response('Too Many Requests', {
            status: 429,
            headers: { 'Retry-After': '1' },
          });
        }
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'BONK',
                name: 'Bonk',
                price_usd: '0.000031',
                total_reserve_in_usd: '18000000',
                volume_usd: { h24: '42000000' },
              },
            },
          ],
          included: [],
        });
      }
      return jsonResponse({ data: [] });
    };

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        baseBackoffMs: 100,
        maxBackoffMs: 1500,
        sleep: async (ms) => {
          sleepCalls.push(ms);
        },
      }
    );

    const res = await provider.getTokensMarketQuality([BONK_MINT]);
    expect(attempts).toBe(2);
    expect(sleepCalls).toEqual([1000]);
    expect(res[BONK_MINT]?.referencePriceUsd).toBe(0.000031);
    expect(res[BONK_MINT]?.degraded).toBe(false);
  });

  it('degrades gracefully and enforces host cooldown on persistent HTTP 429 without crashing', async () => {
    let fetchCalls = 0;
    const mockFetch: typeof fetch = async () => {
      fetchCalls++;
      return new Response('Rate limited', { status: 429, headers: { 'Retry-After': '10' } });
    };

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        maxRetries: 1,
        baseBackoffMs: 10,
        maxBackoffMs: 20,
        rateLimitCooldownMs: 15_000,
        sleep: async () => {},
      }
    );

    const first = await provider.getTokensMarketQuality([BONK_MINT]);
    expect(first[BONK_MINT]?.referencePriceUsd).toBeNull();
    expect(first[BONK_MINT]?.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(first[BONK_MINT]?.degraded).toBe(true);
    expect(first[BONK_MINT]?.warnings.some((w) => w.includes('429'))).toBe(true);
    expect(fetchCalls).toBe(2); // initial + 1 retry

    // Immediate second call within cooldown must short-circuit without calling upstream
    const second = await provider.getTokensMarketQuality([DEVNET_TRAP_MINT]);
    expect(second[DEVNET_TRAP_MINT]?.referencePriceUsd).toBeNull();
    expect(second[DEVNET_TRAP_MINT]?.degraded).toBe(true);
    expect(second[DEVNET_TRAP_MINT]?.warnings.some((w) => w.includes('cooldown'))).toBe(true);
    expect(fetchCalls).toBe(2);
  });

  it('falls back to stale cached data when upstream fails after fresh TTL expires', async () => {
    let nowMs = FIXED_NOW_MS;
    let shouldFail = false;

    const mockFetch: typeof fetch = async (input) => {
      if (shouldFail) {
        return new Response('Service Unavailable', { status: 503 });
      }
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 190.5, usd_24h_vol: 2000000, usd_24h_change: 2.1 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      return jsonResponse({ data: [] });
    };

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => nowMs }),
        now: () => nowMs,
        maxRetries: 0,
        sleep: async () => {},
      }
    );

    const fresh = await provider.getTokensMarketQuality([SOL_MINT]);
    expect(fresh[SOL_MINT]?.referencePriceUsd).toBe(190.5);
    expect(fresh[SOL_MINT]?.degraded).toBe(false);

    // Advance past fresh TTL (60s > 45s), still inside stale TTL (300s)
    nowMs += 60_000;
    shouldFail = true;

    const staleFallback = await provider.getTokensMarketQuality([SOL_MINT]);
    expect(staleFallback[SOL_MINT]?.referencePriceUsd).toBe(190.5);
    expect(staleFallback[SOL_MINT]?.largestPoolLiquidityUsd).toBe(82500000.25);
    expect(staleFallback[SOL_MINT]?.degraded).toBe(true);
    expect(staleFallback[SOL_MINT]?.warnings.length).toBeGreaterThan(0);
  });

  it('handles upstream request timeout cleanly via AbortController', async () => {
    const mockFetch: typeof fetch = async (_input, init) =>
      new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          const err = new Error('The operation was aborted.');
          err.name = 'AbortError';
          reject(err);
        });
      });

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        timeoutMs: 50,
        maxRetries: 0,
        sleep: async () => {},
      }
    );

    const res = await provider.getTokensMarketQuality([BONK_MINT]);
    expect(res[BONK_MINT]?.referencePriceUsd).toBeNull();
    expect(res[BONK_MINT]?.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(res[BONK_MINT]?.degraded).toBe(true);
    expect(res[BONK_MINT]?.warnings.some((w) => w.toLowerCase().includes('timeout'))).toBe(true);
  });

  it('falls back to /search/pools when tokens/multi omits top_pools and preserves primary metrics if secondary calls fail', async () => {
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'BONK',
                name: 'Bonk',
                price_usd: '0.000032',
                total_reserve_in_usd: '25000000',
                volume_usd: { h24: '50000000' },
              },
            },
          ],
          included: [],
        });
      }
      if (url.includes('/search/pools')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${POOL_SOL_USDC_BIG}`,
              type: 'pool',
              attributes: {
                address: POOL_SOL_USDC_BIG,
                name: 'BONK / SOL',
                pool_created_at: POOL_CREATED_ISO,
                reserve_in_usd: '9000000',
                volume_usd: { h24: '15000000' },
                price_change_percentage: { h24: '-2.5' },
                transactions: { h24: { buys: 1200, sells: 900 } },
              },
            },
          ],
        });
      }
      if (url.includes('/info')) {
        return jsonResponse(createTokenInfoPayload(BONK_MINT, 'BONK', 'Bonk', null));
      }
      if (url.includes('/ohlcv/hour')) {
        return jsonResponse(createOhlcvPayload());
      }
      if (url.includes('/trades')) {
        return new Response('Upstream error', { status: 503 });
      }
      return jsonResponse({ data: [] });
    };

    const provider = new MarketDataProvider(
      {},
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        maxRetries: 0,
        sleep: async () => {},
      }
    );

    const res = await provider.getTokenMarketQuality(BONK_MINT);
    expect(res.referencePriceUsd).toBe(0.000032);
    expect(res.largestPoolAddress).toBe(POOL_SOL_USDC_BIG);
    expect(res.poolAgeHours).toBe(240);
    expect(res.ohlcv24h).toHaveLength(2);
    expect(res.recentTrades).toEqual([]);
    expect(res.degraded).toBe(true);
    expect(res.warnings.length).toBeGreaterThan(0);
  });
});

describe('Hono marketRoutes sub-router (/v1/market/*)', () => {
  function buildMountedApp(fetchFn: typeof fetch) {
    const app = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
    const routes = createMarketRoutes({
      createProvider: (env) =>
        new MarketDataProvider(env, {
          fetchFn,
          cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
          now: () => FIXED_NOW_MS,
          maxRetries: 0,
          sleep: async () => {},
        }),
    });
    app.route('/v1/market', routes);
    return app;
  }

  it('GET /v1/market/tokens validates query params and returns strict contract shape by default', async () => {
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 182.45, usd_24h_vol: 3400000000, usd_24h_change: 4.12 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      return jsonResponse({ data: [] });
    };

    const app = buildMountedApp(mockFetch);

    // Missing mints -> 400
    const missingRes = await app.request('/v1/market/tokens');
    expect(missingRes.status).toBe(400);
    const missingBody = (await missingRes.json()) as { ok: boolean; error: { code: string } };
    expect(missingBody.ok).toBe(false);
    expect(missingBody.error.code).toBe('INVALID_REQUEST');

    // Invalid Base58 -> 400
    const badRes = await app.request('/v1/market/tokens?mints=not-valid-base58!');
    expect(badRes.status).toBe(400);

    // >30 mints -> 400
    const tooMany = Array.from({ length: 31 }, (_, i) =>
      `So11111111111111111111111111111111111111${String(i).padStart(2, '1')}A`
    ).join(',');
    const overLimitRes = await app.request(`/v1/market/tokens?mints=${tooMany}`);
    expect(overLimitRes.status).toBe(400);

    // Valid batch request (SOL + untracked Devnet mint)
    const okRes = await app.request(
      `/v1/market/tokens?mints=${SOL_MINT},${DEVNET_TRAP_MINT}`
    );
    expect(okRes.status).toBe(200);
    const body = (await okRes.json()) as MarketTokensResponse;
    expect(body.ok).toBe(true);
    expect(body.tier).toBe('keyless');
    expect(body.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(body.tokens[SOL_MINT]?.referencePriceUsd).toBe(182.45);
    expect(body.tokens[DEVNET_TRAP_MINT]?.referencePriceUsd).toBeNull();
    expect(body.tokens[DEVNET_TRAP_MINT]?.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    // Strict contract shape omits extra enriched keys when detailed is not requested
    expect('ohlcv24h' in (body.tokens[SOL_MINT] as unknown as Record<string, unknown>)).toBe(false);
  });

  it('GET /v1/market/token/:mint returns full Market Quality payload and survives upstream 429', async () => {
    const failingFetch = vi.fn(async () => new Response('Rate limited', { status: 429 }));
    const app = buildMountedApp(failingFetch as unknown as typeof fetch);

    const res = await app.request(`/v1/market/token/${DEVNET_TRAP_MINT}`);
    expect(res.status).toBe(200);
    expect(res.headers.get('Cache-Control')).toBe('no-store');
    const json = (await res.json()) as {
      ok: true;
      tier: 'keyless' | 'pro';
      token: EnrichedMarketQualityInfo;
      attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
    };

    expect(json.ok).toBe(true);
    expect(json.tier).toBe('keyless');
    expect(json.token.referencePriceUsd).toBeNull();
    expect(json.token.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(json.token.degraded).toBe(true);
    expect(json.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
  });

  it('GET /v1/market/pools/search, /pools/:pool/ohlcv, and /pools/:pool/trades work cleanly', async () => {
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/search/pools')) {
        return jsonResponse({ data: createSolMultiPayload().included });
      }
      if (url.includes('/ohlcv/hour')) {
        return jsonResponse(createOhlcvPayload());
      }
      if (url.includes('/trades')) {
        return jsonResponse(createTradesPayload());
      }
      return jsonResponse({ data: [] });
    };

    const app = buildMountedApp(mockFetch);

    const searchRes = await app.request('/v1/market/pools/search?query=SOL');
    expect(searchRes.status).toBe(200);
    const searchJson = (await searchRes.json()) as {
      ok: true;
      pools: Array<{ poolAddress: string; liquidityUsd: number }>;
    };
    expect(searchJson.ok).toBe(true);
    // Sorted by liquidity descending
    expect(searchJson.pools[0]?.poolAddress).toBe(POOL_SOL_USDC_BIG);

    const ohlcvRes = await app.request(`/v1/market/pools/${POOL_SOL_USDC_BIG}/ohlcv`);
    expect(ohlcvRes.status).toBe(200);
    const ohlcvJson = (await ohlcvRes.json()) as { ok: true; ohlcv24h: unknown[] };
    expect(ohlcvJson.ohlcv24h).toHaveLength(2);

    const tradesRes = await app.request(`/v1/market/pools/${POOL_SOL_USDC_BIG}/trades`);
    expect(tradesRes.status).toBe(200);
    const tradesJson = (await tradesRes.json()) as { ok: true; recentTrades: unknown[] };
    expect(tradesJson.recentTrades).toHaveLength(2);
  });

  it('GET /v1/market/tokens?detailed=true returns enriched Market Quality and auto-upgrades to Pro via env binding', async () => {
    const syntheticTestKey = 'CG-TEST-ROUTE-PRO-KEY';
    const mockFetch: typeof fetch = async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      expect(headers['x-cg-pro-api-key']).toBe(syntheticTestKey);
      expect(url).toContain('https://pro-api.coingecko.com/api/v3/');

      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 184.2, usd_24h_vol: 3100000000, usd_24h_change: 3.1 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      if (url.includes('/info')) {
        return jsonResponse(createTokenInfoPayload(SOL_MINT, 'SOL', 'Solana', 'solana'));
      }
      if (url.includes('/ohlcv/hour')) {
        return jsonResponse(createOhlcvPayload());
      }
      if (url.includes('/trades')) {
        return jsonResponse(createTradesPayload());
      }
      if (url.includes('/top_holders')) {
        return jsonResponse({
          data: { attributes: { holders: [{ percentage: '15.5' }, { percentage: '12.0' }] } },
        });
      }
      if (url.includes('/holders_chart')) {
        return jsonResponse({
          data: { attributes: { token_holders_list: [[1797200000, '210000']] } },
        });
      }
      return jsonResponse({ data: [] });
    };

    const app = buildMountedApp(mockFetch);
    const res = await app.request(
      `/v1/market/tokens?mints=${SOL_MINT}&detailed=true`,
      undefined,
      { COINGECKO_API_KEY: syntheticTestKey }
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as {
      ok: true;
      tier: 'keyless' | 'pro';
      tokens: Record<string, EnrichedMarketQualityInfo>;
      attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
    };

    expect(body.ok).toBe(true);
    expect(body.tier).toBe('pro');
    expect(body.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    const sol = body.tokens[SOL_MINT]!;
    expect(sol.referencePriceUsd).toBe(184.2);
    expect(sol.priceUnavailableReason).toBeNull();
    expect(sol.poolAgeHours).toBe(240);
    expect(sol.top10HolderSharePct).toBe(27.5);
    expect(sol.ohlcv24h).toHaveLength(2);
    expect(sol.recentTrades).toHaveLength(2);
    expect(sol.holdersChart).toEqual([{ timestampSec: 1797200000, holderCount: 210000 }]);
  });

  it('isolates keyless and Pro cache entries in a shared MarketCache', async () => {
    const sharedCache = new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS });

    const keylessFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 180.0 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      return jsonResponse({ data: [] });
    };

    const proFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/simple/price')) {
        return jsonResponse({ solana: { usd: 181.25 } });
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse(createSolMultiPayload());
      }
      if (url.includes('/top_holders')) {
        return jsonResponse({
          data: { attributes: { holders: [{ percentage: '31.4' }] } },
        });
      }
      return jsonResponse({ data: [] });
    };

    const keylessProvider = new MarketDataProvider(
      {},
      { fetchFn: keylessFetch, cache: sharedCache, now: () => FIXED_NOW_MS, sleep: async () => {} }
    );
    const proProvider = new MarketDataProvider(
      { COINGECKO_API_KEY: 'CG-TEST-ISOLATION-KEY' },
      { fetchFn: proFetch, cache: sharedCache, now: () => FIXED_NOW_MS, sleep: async () => {} }
    );

    const kRes = await keylessProvider.getTokensMarketQuality([SOL_MINT]);
    expect(kRes[SOL_MINT]?.dataTier).toBe('keyless');
    expect(kRes[SOL_MINT]?.referencePriceUsd).toBe(180.0);
    expect(kRes[SOL_MINT]?.top10HolderSharePct).toBeNull();

    const pRes = await proProvider.getTokensMarketQuality([SOL_MINT]);
    expect(pRes[SOL_MINT]?.dataTier).toBe('pro');
    expect(pRes[SOL_MINT]?.referencePriceUsd).toBe(181.25);
    expect(pRes[SOL_MINT]?.top10HolderSharePct).toBe(31.4);
  });
});

function createMockSplMintAccount(params: {
  decimals: number;
  mintAuthority?: PublicKey | null;
  freezeAuthority?: PublicKey | null;
}) {
  const data = Buffer.alloc(MintLayout.span);
  MintLayout.encode(
    {
      mintAuthorityOption: params.mintAuthority ? 1 : 0,
      mintAuthority: params.mintAuthority ?? PublicKey.default,
      supply: 1_000_000_000n,
      decimals: params.decimals,
      isInitialized: true,
      freezeAuthorityOption: params.freezeAuthority ? 1 : 0,
      freezeAuthority: params.freezeAuthority ?? PublicKey.default,
    },
    data
  );
  return {
    data,
    executable: false,
    lamports: 1_461_600,
    owner: TOKEN_PROGRAM_ID,
    rentEpoch: 0,
  };
}

function createGeckoPoolDetailPayload(params: {
  poolAddress: string;
  baseMint: string;
  baseSymbol: string;
  baseName: string;
  quoteMint?: string;
  quoteSymbol?: string;
  basePriceUsd?: string | null;
  reserveUsd?: string;
}) {
  const quoteMint = params.quoteMint ?? SOL_MINT;
  const quoteSymbol = params.quoteSymbol ?? 'SOL';
  return {
    data: {
      id: `solana_${params.poolAddress}`,
      type: 'pool',
      attributes: {
        address: params.poolAddress,
        name: `${params.baseSymbol} / ${quoteSymbol}`,
        pool_created_at: POOL_CREATED_ISO,
        reserve_in_usd: params.reserveUsd ?? '2500000',
        base_token_price_usd: params.basePriceUsd === undefined ? '0.0000315' : params.basePriceUsd,
        quote_token_price_usd: '182.45',
        price_change_percentage: { h24: '5.4' },
        volume_usd: { h24: '1400000' },
        transactions: { h24: { buys: 850, sells: 650 } },
      },
      relationships: {
        base_token: { data: { id: `solana_${params.baseMint}`, type: 'token' } },
        quote_token: { data: { id: `solana_${quoteMint}`, type: 'token' } },
        dex: { data: { id: 'raydium', type: 'dex' } },
      },
    },
    included: [
      {
        id: `solana_${params.baseMint}`,
        type: 'token',
        attributes: {
          address: params.baseMint,
          symbol: params.baseSymbol,
          name: params.baseName,
          decimals: 5,
        },
      },
      {
        id: `solana_${quoteMint}`,
        type: 'token',
        attributes: {
          address: quoteMint,
          symbol: quoteSymbol,
          name: 'Wrapped SOL',
          decimals: 9,
        },
      },
    ],
  };
}

describe('P0-2 Pool URL -> Base Token Mint Resolution (/v1/market/resolve-pool)', () => {
  const POOL_BONK_SOL = 'BjZKz1z4UMjJPvwyzzSPRbz2hbQ11vB8f8V7G9W7r7oM';
  const POOL_DEX_ONLY = '8sLbNZoA1cfnvMJLPfp98ZLAnFSYCFApfJKMbiXNLwxj';

  it('parsePoolUrl extracts DexScreener and GeckoTerminal Solana pool addresses and rejects unsupported URLs', () => {
    expect(
      parsePoolUrl(`https://dexscreener.com/solana/${POOL_BONK_SOL}?maker=abc`)
    ).toEqual({
      dex: 'dexscreener',
      poolAddress: POOL_BONK_SOL,
      originalUrl: `https://dexscreener.com/solana/${POOL_BONK_SOL}?maker=abc`,
    });

    expect(
      parsePoolUrl(`https://www.geckoterminal.com/solana/pools/${POOL_BONK_SOL}/?utm_source=x`)
    ).toEqual({
      dex: 'geckoterminal',
      poolAddress: POOL_BONK_SOL,
      originalUrl: `https://www.geckoterminal.com/solana/pools/${POOL_BONK_SOL}/?utm_source=x`,
    });

    expect(parsePoolUrl(`https://geckoterminal.com/solana/tokens/${BONK_MINT}`)).toBeNull();
    expect(parsePoolUrl(`https://pump.fun/coin/${BONK_MINT}`)).toBeNull();
    expect(parsePoolUrl('https://dexscreener.com/solana/not-a-valid-address!')).toBeNull();
    expect(parsePoolUrl('ftp://dexscreener.com/solana/' + POOL_BONK_SOL)).toBeNull();
  });

  it('resolves GeckoTerminal URL via CoinGecko/GeckoTerminal, caches pool->mint mapping, and returns permissions + CoinGecko attribution', async () => {
    let poolDetailFetches = 0;
    const requestedUrls: string[] = [];

    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      requestedUrls.push(url);

      if (url.startsWith(`https://api.geckoterminal.com/api/v2/networks/solana/pools/${POOL_BONK_SOL}`)) {
        poolDetailFetches++;
        return jsonResponse(
          createGeckoPoolDetailPayload({
            poolAddress: POOL_BONK_SOL,
            baseMint: BONK_MINT,
            baseSymbol: 'BONK',
            baseName: 'Bonk',
          })
        );
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'BONK',
                name: 'Bonk',
                price_usd: '0.0000315',
                total_reserve_in_usd: '12500000',
                volume_usd: { h24: '28000000' },
              },
            },
          ],
          included: [],
        });
      }
      if (url.includes(`/tokens/${BONK_MINT}/info`)) {
        return jsonResponse(createTokenInfoPayload(BONK_MINT, 'BONK', 'Bonk', null));
      }
      throw new Error(`Unexpected upstream URL: ${url}`);
    };

    const sharedCache = new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS });
    const mockAuthority = new PublicKey(SOL_MINT);
    const mockRpc: SolanaRpcAdapter = {
      async getAccountInfo() {
        return createMockSplMintAccount({
          decimals: 5,
          mintAuthority: mockAuthority,
          freezeAuthority: null,
        });
      },
      async getMultipleAccountsInfo() {
        return [];
      },
      async getAddressLookupTable() {
        return null;
      },
      async getLatestBlockhash() {
        return { blockhash: '11111111111111111111111111111111', lastValidBlockHeight: 1 };
      },
      async getTokenAccountsByOwner() {
        return [];
      },
    };

    const app = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
    app.route(
      '/v1/market',
      createMarketRoutes({
        createProvider: (env) =>
          new MarketDataProvider(env, {
            fetchFn: mockFetch,
            cache: sharedCache,
            now: () => FIXED_NOW_MS,
            maxRetries: 0,
            sleep: async () => {},
          }),
        createRpc: () => mockRpc,
      })
    );

    const encodedUrl = encodeURIComponent(
      `https://www.geckoterminal.com/solana/pools/${POOL_BONK_SOL}?utm=test`
    );
    const res1 = await app.request(`/v1/market/resolve-pool?url=${encodedUrl}`);
    expect(res1.status).toBe(200);

    const body1 = (await res1.json()) as {
      ok: true;
      dex: string;
      poolAddress: string;
      resolvedBy: string;
      cached: boolean;
      mint: string;
      symbol: string | null;
      name: string | null;
      decimals: number | null;
      tokenProgram: string;
      existingTokenPermissions: PermissionItem[];
      marketQuality: MarketQualityInfo;
      attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
    };

    expect(body1.ok).toBe(true);
    expect(body1.dex).toBe('geckoterminal');
    expect(body1.poolAddress).toBe(POOL_BONK_SOL);
    expect(body1.resolvedBy).toBe('geckoterminal');
    expect(body1.cached).toBe(false);
    expect(body1.mint).toBe(BONK_MINT);
    expect(body1.symbol).toBe('BONK');
    expect(body1.name).toBe('Bonk');
    expect(body1.decimals).toBe(5);
    expect(body1.tokenProgram).toBe('spl-token');
    expect(body1.existingTokenPermissions).toHaveLength(1);
    expect(body1.existingTokenPermissions[0]?.kind).toBe('MINT_AUTHORITY_ACTIVE');
    expect(body1.marketQuality.referencePriceUsd).toBe(0.0000315);
    expect(body1.marketQuality.largestPoolLiquidityUsd).toBe(12500000);
    expect(body1.marketQuality.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(body1.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(poolDetailFetches).toBe(1);
    expect(requestedUrls.some((u) => u.includes('dexscreener.com'))).toBe(false);

    // Second lookup must reuse cached pool -> mint mapping (0 extra /pools/:pool calls)
    const res2 = await app.request(
      `/v1/market/resolve-pool?dex=geckoterminal&pool=${POOL_BONK_SOL}`
    );
    expect(res2.status).toBe(200);
    const body2 = (await res2.json()) as typeof body1;
    expect(body2.cached).toBe(true);
    expect(body2.mint).toBe(BONK_MINT);
    expect(poolDetailFetches).toBe(1);
  });

  it('uses CoinGecko Pro /onchain/networks/solana/pools/:pool when COINGECKO_API_KEY is set without calling DexScreener', async () => {
    const syntheticKey = 'CG-TEST-PRO-POOL-KEY';
    const requests: Array<{ url: string; headers: Record<string, string> }> = [];

    const mockFetch: typeof fetch = async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      requests.push({ url, headers });

      if (url.startsWith(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/pools/${POOL_BONK_SOL}`)) {
        return jsonResponse(
          createGeckoPoolDetailPayload({
            poolAddress: POOL_BONK_SOL,
            baseMint: BONK_MINT,
            baseSymbol: 'BONK',
            baseName: 'Bonk',
          })
        );
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'BONK',
                name: 'Bonk',
                price_usd: '0.000032',
                total_reserve_in_usd: '19000000',
                volume_usd: { h24: '35000000' },
              },
            },
          ],
          included: [],
        });
      }
      if (url.includes('/info')) {
        return jsonResponse(createTokenInfoPayload(BONK_MINT, 'BONK', 'Bonk', null));
      }
      if (url.includes('/top_holders')) {
        return jsonResponse({
          data: { attributes: { holders: [{ percentage: '12.5' }, { percentage: '7.5' }] } },
        });
      }
      throw new Error(`Unexpected Pro pool URL: ${url}`);
    };

    const provider = new MarketDataProvider(
      { COINGECKO_API_KEY: syntheticKey },
      {
        fetchFn: mockFetch,
        cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
        now: () => FIXED_NOW_MS,
        maxRetries: 0,
        sleep: async () => {},
      }
    );

    const res = await provider.resolvePoolToToken({
      url: `https://dexscreener.com/solana/${POOL_BONK_SOL}`,
    });

    expect(res.found).toBe(true);
    expect(res.resolvedBy).toBe('coingecko-pro');
    expect(res.mint).toBe(BONK_MINT);
    expect(res.tier).toBe('pro');
    expect(res.marketQuality?.referencePriceUsd).toBe(0.000032);
    expect(res.marketQuality?.top10HolderSharePct).toBe(20);
    expect(res.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(requests.some((r) => r.url.includes('dexscreener.com'))).toBe(false);
    for (const req of requests) {
      expect(req.headers['x-cg-pro-api-key']).toBe(syntheticKey);
    }
  });

  it('falls back to DexScreener public API ONLY on 404 for DexScreener pairs, never faking $0.00 when CoinGecko price is unavailable', async () => {
    const syntheticKey = 'CG-TEST-FALLBACK-KEY';
    const requests: Array<{ url: string; headers: Record<string, string> }> = [];

    const mockFetch: typeof fetch = async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      requests.push({ url, headers });

      if (url.includes(`/pools/${POOL_DEX_ONLY}`)) {
        return new Response('Not Found', { status: 404 });
      }
      if (url === `https://api.dexscreener.com/latest/dex/pairs/solana/${POOL_DEX_ONLY}`) {
        // Must NEVER leak CoinGecko Pro API key to DexScreener
        expect(headers['x-cg-pro-api-key']).toBeUndefined();
        return jsonResponse({
          pairs: [
            {
              chainId: 'solana',
              dexId: 'raydium',
              pairAddress: POOL_DEX_ONLY,
              baseToken: {
                address: DEVNET_TRAP_MINT,
                symbol: 'NEWCOIN',
                name: 'Unpriced New Token',
              },
              quoteToken: {
                address: SOL_MINT,
                symbol: 'SOL',
                name: 'Wrapped SOL',
              },
            },
          ],
        });
      }
      // CoinGecko does not yet track DEVNET_TRAP_MINT -> missing price honesty!
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({ data: [], included: [] });
      }
      if (url.includes('/info') || url.includes('/top_holders')) {
        return new Response('Not Found', { status: 404 });
      }
      throw new Error(`Unexpected fallback URL: ${url}`);
    };

    const app = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
    app.route(
      '/v1/market',
      createMarketRoutes({
        createProvider: (env) =>
          new MarketDataProvider(env, {
            fetchFn: mockFetch,
            cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
            now: () => FIXED_NOW_MS,
            maxRetries: 0,
            sleep: async () => {},
          }),
        createRpc: () => null,
      })
    );

    const dexUrl = encodeURIComponent(`https://dexscreener.com/solana/${POOL_DEX_ONLY}`);
    const res = await app.request(
      `/v1/market/resolve-pool?url=${dexUrl}`,
      undefined,
      { COINGECKO_API_KEY: syntheticKey }
    );
    expect(res.status).toBe(200);

    const body = (await res.json()) as {
      ok: true;
      dex: string;
      resolvedBy: string;
      mint: string;
      symbol: string | null;
      name: string | null;
      marketQuality: MarketQualityInfo;
      warnings: string[];
      attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
    };

    expect(body.ok).toBe(true);
    expect(body.dex).toBe('dexscreener');
    expect(body.resolvedBy).toBe('dexscreener');
    expect(body.mint).toBe(DEVNET_TRAP_MINT);
    expect(body.symbol).toBe('NEWCOIN');
    expect(body.name).toBe('Unpriced New Token');
    // Missing price MUST be null (never $0.00!)
    expect(body.marketQuality.referencePriceUsd).toBeNull();
    expect(body.marketQuality.referencePriceUsd).not.toBe(0);
    expect(body.marketQuality.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(body.warnings).toContain(PRICE_UNAVAILABLE_MESSAGE);
    expect(body.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
    expect(requests.some((r) => r.url.includes('api.dexscreener.com'))).toBe(true);
  });

  it('does NOT call DexScreener on GeckoTerminal 404 or on non-404 errors, and validates query params', async () => {
    const requestedUrls: string[] = [];
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      requestedUrls.push(url);
      if (url.includes(`/pools/${POOL_DEX_ONLY}`)) {
        return new Response('Not Found', { status: 404 });
      }
      if (url.includes(`/pools/${POOL_BONK_SOL}`)) {
        return new Response('Upstream error', { status: 503 });
      }
      return jsonResponse({ data: [] });
    };

    const app = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
    app.route(
      '/v1/market',
      createMarketRoutes({
        createProvider: (env) =>
          new MarketDataProvider(env, {
            fetchFn: mockFetch,
            cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
            now: () => FIXED_NOW_MS,
            maxRetries: 0,
            sleep: async () => {},
          }),
        createRpc: () => null,
      })
    );

    // 1. Missing params -> 400
    expect((await app.request('/v1/market/resolve-pool')).status).toBe(400);
    // 2. Unsupported dex -> 400
    expect((await app.request(`/v1/market/resolve-pool?dex=raydium&pool=${POOL_BONK_SOL}`)).status).toBe(400);
    // 3. Unsupported URL -> 400
    expect((await app.request(`/v1/market/resolve-pool?url=${encodeURIComponent(`https://pump.fun/coin/${BONK_MINT}`)}`)).status).toBe(400);

    // 4. GeckoTerminal 404 -> returns 404 WITHOUT calling DexScreener
    const gecko404 = await app.request(`/v1/market/resolve-pool?dex=geckoterminal&pool=${POOL_DEX_ONLY}`);
    expect(gecko404.status).toBe(404);
    expect(requestedUrls.some((u) => u.includes('dexscreener.com'))).toBe(false);

    // 5. DexScreener pair when GeckoTerminal returns 503 (NOT 404) -> returns 503 WITHOUT calling DexScreener
    const gecko503 = await app.request(`/v1/market/resolve-pool?dex=dexscreener&pool=${POOL_BONK_SOL}`);
    expect(gecko503.status).toBe(503);
    expect(requestedUrls.some((u) => u.includes('dexscreener.com'))).toBe(false);
  });

  it('survives Solana RPC failure during /v1/market/resolve-pool without losing resolved mint or market quality', async () => {
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes(`/pools/${POOL_BONK_SOL}`)) {
        return jsonResponse(
          createGeckoPoolDetailPayload({
            poolAddress: POOL_BONK_SOL,
            baseMint: BONK_MINT,
            baseSymbol: 'BONK',
            baseName: 'Bonk',
          })
        );
      }
      if (url.includes('/tokens/multi/')) {
        return jsonResponse({
          data: [
            {
              id: `solana_${BONK_MINT}`,
              type: 'token',
              attributes: {
                address: BONK_MINT,
                symbol: 'BONK',
                name: 'Bonk',
                price_usd: '0.0000315',
                total_reserve_in_usd: '12500000',
                volume_usd: { h24: '28000000' },
              },
            },
          ],
          included: [],
        });
      }
      if (url.includes(`/tokens/${BONK_MINT}/info`)) {
        return jsonResponse(createTokenInfoPayload(BONK_MINT, 'BONK', 'Bonk', null));
      }
      return jsonResponse({ data: [] });
    };

    const failingRpc: SolanaRpcAdapter = {
      async getAccountInfo() {
        throw new Error('RPC 429');
      },
      async getMultipleAccountsInfo() {
        return [];
      },
      async getAddressLookupTable() {
        return null;
      },
      async getLatestBlockhash() {
        return { blockhash: '11111111111111111111111111111111', lastValidBlockHeight: 1 };
      },
      async getTokenAccountsByOwner() {
        return [];
      },
    };

    const app = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
    app.route(
      '/v1/market',
      createMarketRoutes({
        createProvider: (env) =>
          new MarketDataProvider(env, {
            fetchFn: mockFetch,
            cache: new MarketCache({ disableDefaultEdgeCache: true, now: () => FIXED_NOW_MS }),
            now: () => FIXED_NOW_MS,
            maxRetries: 0,
            sleep: async () => {},
          }),
        createRpc: () => failingRpc,
      })
    );

    const res = await app.request(`/v1/market/resolve-pool?dex=geckoterminal&pool=${POOL_BONK_SOL}`);
    expect(res.status).toBe(200);
    const body = (await res.json()) as {
      ok: true;
      mint: string;
      tokenProgram: string;
      existingTokenPermissions: PermissionItem[];
      marketQuality: MarketQualityInfo;
      warnings: string[];
      attribution: typeof DEFAULT_COINGECKO_ATTRIBUTION;
    };
    expect(body.mint).toBe(BONK_MINT);
    expect(body.tokenProgram).toBe('unknown');
    expect(body.existingTokenPermissions).toEqual([]);
    expect(body.marketQuality.referencePriceUsd).toBe(0.0000315);
    expect(body.warnings.some((w) => w.toLowerCase().includes('rpc'))).toBe(true);
    expect(body.attribution).toEqual(DEFAULT_COINGECKO_ATTRIBUTION);
  });
});

describe('P1-8 Digital Asset Links (/.well-known/assetlinks.json) & /favicon.png hygiene', () => {
  const RELEASE_SHA256 =
    '4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66';
  const SECOND_CERT_RAW =
    '11223344556677889900aabbccddeeff11223344556677889900aabbccddeeff';
  const SECOND_CERT_NORMALIZED =
    '11:22:33:44:55:66:77:88:99:00:AA:BB:CC:DD:EE:FF:11:22:33:44:55:66:77:88:99:00:AA:BB:CC:DD:EE:FF';

  it('serves /.well-known/assetlinks.json with exact headers, package_name, relation, and normalized SHA-256 fingerprints', async () => {
    const app = new Hono<{ Bindings: WellKnownEnv }>();
    app.route('/', createWellKnownRoutes());

    const res = await app.request(
      '/.well-known/assetlinks.json',
      undefined,
      {
        ANDROID_APP_SHA256: `${RELEASE_SHA256.toLowerCase()}, ${SECOND_CERT_RAW}, ${RELEASE_SHA256}`,
      }
    );

    expect(res.status).toBe(200);
    expect(res.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
    expect(res.headers.get('Cache-Control')).toBe('public, max-age=300');

    const json = (await res.json()) as Array<{
      relation: string[];
      target: {
        namespace: string;
        package_name: string;
        sha256_cert_fingerprints: string[];
      };
    }>;

    expect(json).toEqual([
      {
        relation: ['delegate_permission/common.handle_all_urls'],
        target: {
          namespace: 'android_app',
          package_name: 'app.gatolana.mobile',
          sha256_cert_fingerprints: [RELEASE_SHA256, SECOND_CERT_NORMALIZED],
        },
      },
    ]);

    expect(normalizeSha256Fingerprint(SECOND_CERT_RAW)).toBe(SECOND_CERT_NORMALIZED);
    expect(normalizeSha256Fingerprint('invalid-cert')).toBeNull();
  });

  it('serves /favicon.png reliably as a valid PNG image with HTTP 200', async () => {
    const app = new Hono<{ Bindings: WellKnownEnv }>();
    app.route('/', createWellKnownRoutes());

    const res = await app.request('/favicon.png');
    expect(res.status).toBe(200);
    expect(res.headers.get('Content-Type')).toBe('image/png');

    const bytes = new Uint8Array(await res.arrayBuffer());
    // PNG magic signature: 89 50 4E 47 0D 0A 1A 0A
    expect(Array.from(bytes.slice(0, 8))).toEqual([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
    expect(bytes.byteLength).toBe(809);
  });
});
