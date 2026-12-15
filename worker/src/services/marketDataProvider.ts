/**
 * CoinGecko & GeckoTerminal MarketDataProvider for Gatolana Worker.
 *
 * Dual-tier automatic routing (zero APK rebuild required):
 *   - Default Keyless mode (`COINGECKO_API_KEY` empty):
 *       * CoinGecko Public `/api/v3/simple/price`
 *       * GeckoTerminal Public `/api/v2/networks/solana/tokens/multi/...`,
 *         `/tokens/:mint/info`, `/pools/:pool/ohlcv/hour`,
 *         `/pools/:pool/trades`, `/search/pools`
 *   - Automatic Pro/Analyst mode (`COINGECKO_API_KEY` set via `wrangler secret put`):
 *       * CoinGecko Pro `https://pro-api.coingecko.com/api/v3/...` with
 *         `x-cg-pro-api-key` header, including Onchain endpoints
 *         `/onchain/networks/solana/tokens/:mint/top_holders` and `holders_chart`.
 *
 * Honesty & resilience guarantees:
 *   - Missing price is NEVER coerced to `$0.00`: `referencePriceUsd` is `null`
 *     paired with `priceUnavailableReason` & `priceStatusMessage` set to
 *     `Reference price unavailable — unable to estimate received value`.
 *   - Upstream 429s, 5xx, timeouts, or network errors trigger bounded backoff,
 *     per-host rate-limit cooldown, stale-cache fallback, and graceful degradation
 *     so `/v1/review/*` and `/v1/market/*` never crash.
 *   - API keys are never logged, cached in keys, or serialized in responses.
 */

import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type CoinGeckoAttribution,
  type MarketQualityInfo,
  type SolanaCluster,
  type WorkerEnv,
} from '../types';
import {
  MarketCache,
  extractMarketKv,
  type CacheableEnv,
  type MarketCacheOptions,
} from './cache';

export type MarketDataTier = 'keyless' | 'pro';

export interface MarketTrade {
  txHash: string | null;
  blockTimestampIso: string | null;
  kind: 'buy' | 'sell' | 'unknown';
  volumeUsd: number | null;
  priceFromInUsd: number | null;
  priceToInUsd: number | null;
  fromTokenAmount: string | null;
  toTokenAmount: string | null;
}

export interface MarketOhlcvPoint {
  timestampSec: number;
  open: number;
  high: number;
  low: number;
  close: number;
  volumeUsd: number;
}

export interface MarketHoldersPoint {
  timestampSec: number;
  holderCount: number;
}

export interface MarketPoolSummary {
  poolAddress: string;
  name: string | null;
  liquidityUsd: number | null;
  volume24hUsd: number | null;
  priceChange24hPct: number | null;
  poolCreatedAtIso: string | null;
  poolAgeHours: number | null;
  poolAgeDays: number | null;
  recentTradeCount24h: number | null;
  baseTokenPriceUsd: number | null;
  quoteTokenPriceUsd: number | null;
}

export interface EnrichedMarketQualityInfo extends MarketQualityInfo {
  priceUnavailableReason: string | null;
  poolAgeHours: number | null;
  largestPoolAddress: string | null;
  recentTrades: MarketTrade[];
  ohlcv24h: MarketOhlcvPoint[];
  holdersChart: MarketHoldersPoint[];
  degraded: boolean;
  warnings: string[];
}

export interface PoolSearchResult {
  tier: MarketDataTier;
  query: string;
  pools: MarketPoolSummary[];
  degraded: boolean;
  warnings: string[];
  attribution: CoinGeckoAttribution;
}

export interface PoolOhlcvResult {
  tier: MarketDataTier;
  poolAddress: string;
  ohlcv24h: MarketOhlcvPoint[];
  degraded: boolean;
  warnings: string[];
  attribution: CoinGeckoAttribution;
}

export interface PoolTradesResult {
  tier: MarketDataTier;
  poolAddress: string;
  recentTrades: MarketTrade[];
  degraded: boolean;
  warnings: string[];
  attribution: CoinGeckoAttribution;
}

export type SupportedPoolDex = 'dexscreener' | 'geckoterminal';
export type PoolResolutionSource = 'coingecko-pro' | 'geckoterminal' | 'dexscreener';

export interface ParsedPoolUrlInput {
  dex: SupportedPoolDex;
  poolAddress: string;
  originalUrl: string;
}

export interface ResolvedPoolMapping {
  dex: SupportedPoolDex;
  poolAddress: string;
  baseMint: string;
  symbol: string | null;
  name: string | null;
  quoteMint: string | null;
  quoteSymbol: string | null;
  quoteName: string | null;
  poolName: string | null;
  dexId: string | null;
  resolvedBy: PoolResolutionSource;
}

export interface PoolResolveOptions {
  dex?: SupportedPoolDex;
  poolAddress?: string;
  url?: string;
  includePoolDetails?: boolean;
  includeHolderAnalytics?: boolean;
}

export interface PoolResolveResult {
  found: boolean;
  dex: SupportedPoolDex;
  poolAddress: string;
  resolvedBy: PoolResolutionSource | null;
  cached: boolean;
  mint: string | null;
  symbol: string | null;
  name: string | null;
  quoteMint: string | null;
  quoteSymbol: string | null;
  poolName: string | null;
  tier: MarketDataTier;
  marketQuality: MarketQualityInfo | null;
  token: EnrichedMarketQualityInfo | null;
  degraded: boolean;
  warnings: string[];
  attribution: CoinGeckoAttribution;
}

export interface TokenLookupOptions {
  /** Fetch `/tokens/:mint/info` for extra metadata / CoinGecko ID resolution. */
  includeTokenInfo?: boolean;
  /** Fetch largest pool OHLCV (24h hourly) and recent trades. */
  includePoolDetails?: boolean;
  /** Fetch Pro-only top holders & holders chart when in `pro` mode. */
  includeHolderAnalytics?: boolean;
}

export interface BatchLookupOptions {
  /** Fetch largest pool OHLCV + recent trades for each mint (default false for batch efficiency). */
  includePoolDetails?: boolean;
  /** Fetch `/tokens/:mint/info` when missing metadata (default false for batch efficiency). */
  includeTokenInfo?: boolean;
  /** Fetch Pro-only top holders for small batches (default true in Pro mode for <= 5 mints). */
  includeHolderAnalytics?: boolean;
}

export interface MarketDataProviderOptions {
  fetchFn?: typeof fetch;
  cache?: MarketCache;
  cacheOptions?: MarketCacheOptions;
  /** Timeout per upstream request in milliseconds (default 6000). */
  timeoutMs?: number;
  /** Max retries on 429 / 5xx / timeout (default 2). */
  maxRetries?: number;
  /** Base exponential backoff delay in milliseconds (default 250). */
  baseBackoffMs?: number;
  /** Upper bound for any single retry delay in milliseconds (default 2000). */
  maxBackoffMs?: number;
  /** Host-level cooldown after exhausting retries on HTTP 429 (default 15000). */
  rateLimitCooldownMs?: number;
  /** Injectable sleep function for deterministic tests. */
  sleep?: (ms: number) => Promise<void>;
  /** Injectable clock for deterministic tests. */
  now?: () => number;
}

const COINGECKO_PUBLIC_BASE = 'https://api.coingecko.com/api/v3';
const GECKOTERMINAL_PUBLIC_BASE = 'https://api.geckoterminal.com/api/v2';
const COINGECKO_PRO_BASE = 'https://pro-api.coingecko.com/api/v3';
const DEXSCREENER_PUBLIC_BASE = 'https://api.dexscreener.com/latest/dex';

const BASE58_SOLANA_ADDRESS_RE = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
const WRAPPED_SOL_MINT = 'So11111111111111111111111111111111111111112';
const NATIVE_SOL_SYSTEM_MINT = '11111111111111111111111111111111';

const MAX_BATCH_MINTS = 30;
const MAX_AUTO_HOLDER_BATCH = 5;
const MAX_RECENT_TRADES = 20;

const TTL_SIMPLE_PRICE_SEC = 30;
const TTL_MULTI_TOKEN_SEC = 45;
const TTL_UNTRACKED_TOKEN_SEC = 30;
const TTL_TOKEN_INFO_SEC = 300;
const TTL_POOL_OHLCV_SEC = 180;
const TTL_POOL_TRADES_SEC = 30;
const TTL_SEARCH_POOLS_SEC = 60;
const TTL_HOLDERS_SEC = 300;
const TTL_POOL_RESOLUTION_SEC = 3600;
const STALE_TTL_POOL_RESOLUTION_SEC = 86400;

interface CanonicalTokenMeta {
  coinId: string;
  symbol: string;
  name: string;
  onchainMint: string;
}

const CANONICAL_SOLANA_MINTS: Record<string, CanonicalTokenMeta> = {
  [WRAPPED_SOL_MINT]: {
    coinId: 'solana',
    symbol: 'SOL',
    name: 'Solana',
    onchainMint: WRAPPED_SOL_MINT,
  },
  [NATIVE_SOL_SYSTEM_MINT]: {
    coinId: 'solana',
    symbol: 'SOL',
    name: 'Solana',
    onchainMint: WRAPPED_SOL_MINT,
  },
  EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v: {
    coinId: 'usd-coin',
    symbol: 'USDC',
    name: 'USD Coin',
    onchainMint: 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v',
  },
  Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB: {
    coinId: 'tether',
    symbol: 'USDT',
    name: 'Tether',
    onchainMint: 'Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB',
  },
};

interface UpstreamFetchResult<T> {
  ok: boolean;
  data: T | null;
  status: number | null;
  rateLimited: boolean;
  notFound: boolean;
  errorMessage: string | null;
}

interface SimplePriceEntry {
  usd?: number;
  usd_24h_vol?: number;
  usd_24h_change?: number;
}

interface GeckoPoolResource {
  id?: string;
  type?: string;
  attributes?: {
    address?: string;
    name?: string;
    pool_created_at?: string | null;
    reserve_in_usd?: string | number | null;
    base_token_price_usd?: string | number | null;
    quote_token_price_usd?: string | number | null;
    price_change_percentage?: {
      h24?: string | number | null;
    };
    volume_usd?: {
      h24?: string | number | null;
    };
    transactions?: {
      h24?: {
        buys?: number | null;
        sells?: number | null;
      };
    };
  };
}

interface GeckoTokenResource {
  id?: string;
  type?: string;
  attributes?: {
    address?: string;
    name?: string | null;
    symbol?: string | null;
    price_usd?: string | number | null;
    total_reserve_in_usd?: string | number | null;
    volume_usd?: {
      h24?: string | number | null;
    };
  };
  relationships?: {
    top_pools?: {
      data?: Array<{ id?: string; type?: string }>;
    };
  };
}

interface GeckoMultiTokensResponse {
  data?: GeckoTokenResource[];
  included?: GeckoPoolResource[];
}

interface GeckoTokenInfoResponse {
  data?: {
    id?: string;
    type?: string;
    attributes?: {
      address?: string;
      name?: string | null;
      symbol?: string | null;
      coingecko_coin_id?: string | null;
      holders?: {
        count?: number | null;
        distribution_percentage?: {
          top_10?: string | number | null;
        };
      };
    };
  };
}

interface GeckoOhlcvResponse {
  data?: {
    attributes?: {
      ohlcv_list?: unknown[];
    };
  };
}

interface GeckoTradesResponse {
  data?: Array<{
    attributes?: {
      tx_hash?: string | null;
      block_timestamp?: string | null;
      kind?: string | null;
      volume_in_usd?: string | number | null;
      price_from_in_usd?: string | number | null;
      price_to_in_usd?: string | number | null;
      from_token_amount?: string | number | null;
      to_token_amount?: string | number | null;
    };
  }>;
}

interface GeckoSearchPoolsResponse {
  data?: GeckoPoolResource[];
}

interface GeckoPoolDetailResource extends GeckoPoolResource {
  relationships?: {
    base_token?: {
      data?: { id?: string; type?: string } | null;
    };
    quote_token?: {
      data?: { id?: string; type?: string } | null;
    };
    dex?: {
      data?: { id?: string; type?: string } | null;
    };
  };
}

interface GeckoIncludedTokenResource {
  id?: string;
  type?: string;
  attributes?: {
    address?: string;
    name?: string | null;
    symbol?: string | null;
    decimals?: number | null;
  };
}

interface GeckoPoolDetailResponse {
  data?: GeckoPoolDetailResource;
  included?: GeckoIncludedTokenResource[];
}

interface DexScreenerToken {
  address?: string | null;
  name?: string | null;
  symbol?: string | null;
}

interface DexScreenerPair {
  chainId?: string | null;
  dexId?: string | null;
  pairAddress?: string | null;
  baseToken?: DexScreenerToken | null;
  quoteToken?: DexScreenerToken | null;
}

interface DexScreenerPairResponse {
  pair?: DexScreenerPair | null;
  pairs?: DexScreenerPair[] | null;
}

interface ProTopHoldersResponse {
  data?:
    | {
        attributes?: {
          holders?: Array<{
            percentage?: string | number | null;
          }>;
        };
      }
    | Array<{
        attributes?: {
          percentage?: string | number | null;
        };
        percentage?: string | number | null;
      }>;
}

interface ProHoldersChartResponse {
  data?: {
    attributes?: {
      token_holders_list?: unknown[];
    };
  };
}

interface ParsedOnchainTokenData {
  mint: string;
  symbol: string | null;
  name: string | null;
  priceUsd: number | null;
  priceChange24hPct: number | null;
  largestPoolAddress: string | null;
  largestPoolLiquidityUsd: number | null;
  poolCreatedAtIso: string | null;
  volume24hUsd: number | null;
  recentTradeCount24h: number | null;
}

interface ParsedTokenInfo {
  symbol: string | null;
  name: string | null;
  coingeckoCoinId: string | null;
  infoTop10HolderSharePct: number | null;
}

function defaultSleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function roundTo2(value: number): number {
  return Math.round(value * 100) / 100;
}

function parseFiniteNumber(raw: unknown): number | null {
  if (raw === null || raw === undefined) {
    return null;
  }
  if (typeof raw === 'string' && raw.trim().length === 0) {
    return null;
  }
  const num = typeof raw === 'number' ? raw : Number(raw);
  return Number.isFinite(num) ? num : null;
}

/**
 * Strictly parses a positive USD price.
 * Never coerces missing, empty, non-finite, zero, or negative values to 0.
 */
export function parsePositivePrice(raw: unknown): number | null {
  const num = parseFiniteNumber(raw);
  if (num === null || num <= 0) {
    return null;
  }
  return num;
}

function parseNonNegativeNumber(raw: unknown): number | null {
  const num = parseFiniteNumber(raw);
  if (num === null || num < 0) {
    return null;
  }
  return num;
}

function parseNonEmptyString(raw: unknown): string | null {
  if (typeof raw !== 'string') {
    return null;
  }
  const trimmed = raw.trim();
  return trimmed.length > 0 ? trimmed : null;
}

export function isValidSolanaAddress(value: string): boolean {
  return BASE58_SOLANA_ADDRESS_RE.test(value.trim());
}

/**
 * Parses supported Solana pool URLs into `{ dex, poolAddress, originalUrl }`:
 *   - `https://dexscreener.com/solana/<pair>` (and `www.dexscreener.com`)
 *   - `https://geckoterminal.com/solana/pools/<pool>` (and `www.geckoterminal.com`)
 */
export function parsePoolUrl(rawUrl: string): ParsedPoolUrlInput | null {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    return null;
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return null;
  }

  if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
    return null;
  }

  const host = parsed.hostname.toLowerCase();
  const segments = parsed.pathname.split('/').filter((segment) => segment.length > 0);

  if (host === 'dexscreener.com' || host === 'www.dexscreener.com') {
    if (segments.length === 2 && segments[0]?.toLowerCase() === 'solana') {
      const poolAddress = segments[1]!.trim();
      if (isValidSolanaAddress(poolAddress)) {
        return {
          dex: 'dexscreener',
          poolAddress,
          originalUrl: trimmed,
        };
      }
    }
    return null;
  }

  if (host === 'geckoterminal.com' || host === 'www.geckoterminal.com') {
    if (
      segments.length === 3 &&
      segments[0]?.toLowerCase() === 'solana' &&
      segments[1]?.toLowerCase() === 'pools'
    ) {
      const poolAddress = segments[2]!.trim();
      if (isValidSolanaAddress(poolAddress)) {
        return {
          dex: 'geckoterminal',
          poolAddress,
          originalUrl: trimmed,
        };
      }
    }
    return null;
  }

  return null;
}

function computePoolAge(
  createdAtRaw: string | null | undefined,
  nowMs: number
): {
  poolCreatedAtIso: string | null;
  poolAgeHours: number | null;
  poolAgeDays: number | null;
} {
  const trimmed = parseNonEmptyString(createdAtRaw);
  if (!trimmed) {
    return { poolCreatedAtIso: null, poolAgeHours: null, poolAgeDays: null };
  }
  const parsedMs = Date.parse(trimmed);
  if (!Number.isFinite(parsedMs)) {
    return { poolCreatedAtIso: null, poolAgeHours: null, poolAgeDays: null };
  }
  const ageHours = Math.max(0, (nowMs - parsedMs) / 3_600_000);
  return {
    poolCreatedAtIso: new Date(parsedMs).toISOString(),
    poolAgeHours: roundTo2(ageHours),
    poolAgeDays: roundTo2(ageHours / 24),
  };
}

function stripSolanaPrefix(id: string | undefined): string | null {
  const raw = parseNonEmptyString(id);
  if (!raw) {
    return null;
  }
  return raw.startsWith('solana_') ? raw.slice('solana_'.length) : raw;
}

function parsePoolResource(pool: GeckoPoolResource, nowMs: number): MarketPoolSummary | null {
  const attrs = pool.attributes;
  const poolAddress = parseNonEmptyString(attrs?.address) ?? stripSolanaPrefix(pool.id);
  if (!poolAddress) {
    return null;
  }

  const liquidityUsd = parseNonNegativeNumber(attrs?.reserve_in_usd);
  const volume24hUsd = parseNonNegativeNumber(attrs?.volume_usd?.h24);
  const priceChange24hPct = parseFiniteNumber(attrs?.price_change_percentage?.h24);
  const age = computePoolAge(attrs?.pool_created_at, nowMs);

  const buys = parseNonNegativeNumber(attrs?.transactions?.h24?.buys);
  const sells = parseNonNegativeNumber(attrs?.transactions?.h24?.sells);
  const recentTradeCount24h =
    buys !== null || sells !== null ? Math.round((buys ?? 0) + (sells ?? 0)) : null;

  return {
    poolAddress,
    name: parseNonEmptyString(attrs?.name),
    liquidityUsd,
    volume24hUsd,
    priceChange24hPct,
    poolCreatedAtIso: age.poolCreatedAtIso,
    poolAgeHours: age.poolAgeHours,
    poolAgeDays: age.poolAgeDays,
    recentTradeCount24h,
    baseTokenPriceUsd: parsePositivePrice(attrs?.base_token_price_usd),
    quoteTokenPriceUsd: parsePositivePrice(attrs?.quote_token_price_usd),
  };
}

function parseRetryAfterMs(headerValue: string | null, nowMs: number): number | null {
  if (!headerValue) {
    return null;
  }
  const trimmed = headerValue.trim();
  if (!trimmed) {
    return null;
  }
  const asSeconds = Number(trimmed);
  if (Number.isFinite(asSeconds) && asSeconds >= 0) {
    return Math.round(asSeconds * 1000);
  }
  const asDateMs = Date.parse(trimmed);
  if (Number.isFinite(asDateMs)) {
    return Math.max(0, asDateMs - nowMs);
  }
  return null;
}

function isRetryableStatus(status: number): boolean {
  return status === 429 || status === 408 || status === 500 || status === 502 || status === 503 || status === 504;
}

/**
 * Projects an `EnrichedMarketQualityInfo` down to the exact frozen Wave 0
 * `MarketQualityInfo` wire contract (`worker/src/types.ts` & Android `Models.kt`).
 */
export function toContractMarketQuality(info: EnrichedMarketQualityInfo): MarketQualityInfo {
  const validPrice = parsePositivePrice(info.referencePriceUsd);
  const priceStatusMessage =
    validPrice === null ? PRICE_UNAVAILABLE_MESSAGE : info.priceStatusMessage;

  return {
    mint: info.mint,
    symbol: info.symbol,
    name: info.name,
    referencePriceUsd: validPrice,
    priceStatusMessage,
    priceChange24hPct: info.priceChange24hPct,
    largestPoolLiquidityUsd: info.largestPoolLiquidityUsd,
    poolAgeDays: info.poolAgeDays,
    poolCreatedAtIso: info.poolCreatedAtIso,
    volume24hUsd: info.volume24hUsd,
    top10HolderSharePct: info.top10HolderSharePct,
    recentTradeCount24h: info.recentTradeCount24h,
    dataTier: info.dataTier,
    sourceCluster: info.sourceCluster,
    fetchedAtIso: info.fetchedAtIso,
    attribution: {
      text: info.attribution.text,
      url: info.attribution.url,
    },
  };
}

export class MarketDataProvider {
  public readonly tier: MarketDataTier;
  private readonly apiKey: string | null;
  private readonly fetchFn: typeof fetch;
  private readonly cache: MarketCache;
  private readonly timeoutMs: number;
  private readonly maxRetries: number;
  private readonly baseBackoffMs: number;
  private readonly maxBackoffMs: number;
  private readonly rateLimitCooldownMs: number;
  private readonly sleep: (ms: number) => Promise<void>;
  private readonly now: () => number;
  private readonly hostCooldownUntilMs = new Map<string, number>();

  constructor(env: (WorkerEnv & CacheableEnv) | undefined = {}, options: MarketDataProviderOptions = {}) {
    const rawKey = env?.COINGECKO_API_KEY?.trim() ?? '';
    this.apiKey = rawKey.length > 0 ? rawKey : null;
    this.tier = this.apiKey ? 'pro' : 'keyless';
    this.fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
    this.now = options.now ?? (() => Date.now());
    this.sleep = options.sleep ?? defaultSleep;
    this.timeoutMs = Math.max(50, options.timeoutMs ?? 6000);
    this.maxRetries = Math.max(0, options.maxRetries ?? 2);
    this.baseBackoffMs = Math.max(0, options.baseBackoffMs ?? 250);
    this.maxBackoffMs = Math.max(this.baseBackoffMs, options.maxBackoffMs ?? 2000);
    this.rateLimitCooldownMs = Math.max(0, options.rateLimitCooldownMs ?? 15_000);

    this.cache =
      options.cache ??
      new MarketCache({
        kv: extractMarketKv(env),
        now: this.now,
        ...options.cacheOptions,
      });
  }

  private get attribution(): CoinGeckoAttribution {
    return { ...DEFAULT_COINGECKO_ATTRIBUTION };
  }

  private buildHeaders(
    target: 'coingecko-pro' | 'coingecko-public' | 'geckoterminal' | 'dexscreener'
  ): Record<string, string> {
    if (target === 'coingecko-pro') {
      const headers: Record<string, string> = {
        Accept: 'application/json',
      };
      if (this.apiKey) {
        headers['x-cg-pro-api-key'] = this.apiKey;
      }
      return headers;
    }
    if (target === 'geckoterminal') {
      return {
        Accept: 'application/json;version=20230302',
      };
    }
    return {
      Accept: 'application/json',
    };
  }

  private endpointUrl(
    kind:
      | 'simple-price'
      | 'tokens-multi'
      | 'token-info'
      | 'pool-detail'
      | 'pool-ohlcv'
      | 'pool-trades'
      | 'search-pools'
      | 'top-holders'
      | 'holders-chart',
    params: { ids?: string[]; mints?: string[]; mint?: string; pool?: string; query?: string }
  ): { url: string; target: 'coingecko-pro' | 'coingecko-public' | 'geckoterminal' } {
    if (this.tier === 'pro') {
      switch (kind) {
        case 'simple-price': {
          const ids = encodeURIComponent((params.ids ?? []).join(','));
          return {
            url: `${COINGECKO_PRO_BASE}/simple/price?ids=${ids}&vs_currencies=usd&include_24hr_vol=true&include_24hr_change=true`,
            target: 'coingecko-pro',
          };
        }
        case 'tokens-multi': {
          const mints = encodeURIComponent((params.mints ?? []).join(','));
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/tokens/multi/${mints}?include=top_pools`,
            target: 'coingecko-pro',
          };
        }
        case 'token-info':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/tokens/${encodeURIComponent(params.mint ?? '')}/info`,
            target: 'coingecko-pro',
          };
        case 'pool-detail':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}?include=base_token,quote_token`,
            target: 'coingecko-pro',
          };
        case 'pool-ohlcv':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}/ohlcv/hour?aggregate=1&limit=24&currency=usd`,
            target: 'coingecko-pro',
          };
        case 'pool-trades':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}/trades`,
            target: 'coingecko-pro',
          };
        case 'search-pools':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/search/pools?query=${encodeURIComponent(params.query ?? '')}&network=solana`,
            target: 'coingecko-pro',
          };
        case 'top-holders':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/tokens/${encodeURIComponent(params.mint ?? '')}/top_holders?holders=10`,
            target: 'coingecko-pro',
          };
        case 'holders-chart':
          return {
            url: `${COINGECKO_PRO_BASE}/onchain/networks/solana/tokens/${encodeURIComponent(params.mint ?? '')}/holders_chart?days=7`,
            target: 'coingecko-pro',
          };
      }
    }

    switch (kind) {
      case 'simple-price': {
        const ids = encodeURIComponent((params.ids ?? []).join(','));
        return {
          url: `${COINGECKO_PUBLIC_BASE}/simple/price?ids=${ids}&vs_currencies=usd&include_24hr_vol=true&include_24hr_change=true`,
          target: 'coingecko-public',
        };
      }
      case 'tokens-multi': {
        const mints = encodeURIComponent((params.mints ?? []).join(','));
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/networks/solana/tokens/multi/${mints}?include=top_pools`,
          target: 'geckoterminal',
        };
      }
      case 'token-info':
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/networks/solana/tokens/${encodeURIComponent(params.mint ?? '')}/info`,
          target: 'geckoterminal',
        };
      case 'pool-detail':
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}?include=base_token,quote_token`,
          target: 'geckoterminal',
        };
      case 'pool-ohlcv':
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}/ohlcv/hour?aggregate=1&limit=24&currency=usd`,
          target: 'geckoterminal',
        };
      case 'pool-trades':
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/networks/solana/pools/${encodeURIComponent(params.pool ?? '')}/trades`,
          target: 'geckoterminal',
        };
      case 'search-pools':
        return {
          url: `${GECKOTERMINAL_PUBLIC_BASE}/search/pools?query=${encodeURIComponent(params.query ?? '')}&network=solana`,
          target: 'geckoterminal',
        };
      case 'top-holders':
      case 'holders-chart':
        throw new Error(`Endpoint ${kind} is only available in Pro/Analyst tier.`);
    }
  }

  private async fetchJsonWithResilience<T>(
    url: string,
    target: 'coingecko-pro' | 'coingecko-public' | 'geckoterminal' | 'dexscreener'
  ): Promise<UpstreamFetchResult<T>> {
    let host = target as string;
    try {
      host = new URL(url).host;
    } catch {
      // keep logical target label
    }

    const cooldownUntil = this.hostCooldownUntilMs.get(host) ?? 0;
    if (cooldownUntil > this.now()) {
      return {
        ok: false,
        data: null,
        status: 429,
        rateLimited: true,
        notFound: false,
        errorMessage: `Rate-limit cooldown active for ${host}`,
      };
    }

    const headers = this.buildHeaders(target);
    let lastStatus: number | null = null;
    let lastError = 'Upstream market request failed';
    let sawRateLimit = false;

    for (let attempt = 0; attempt <= this.maxRetries; attempt++) {
      const controller = new AbortController();
      const timeoutHandle = setTimeout(() => controller.abort(), this.timeoutMs);

      try {
        const response = await this.fetchFn(url, {
          method: 'GET',
          headers,
          signal: controller.signal,
        });
        clearTimeout(timeoutHandle);
        lastStatus = response.status;

        if (response.ok) {
          const parsed = (await response.json()) as T;
          return {
            ok: true,
            data: parsed,
            status: response.status,
            rateLimited: false,
            notFound: false,
            errorMessage: null,
          };
        }

        if (response.status === 404) {
          return {
            ok: false,
            data: null,
            status: 404,
            rateLimited: false,
            notFound: true,
            errorMessage: null,
          };
        }

        if (response.status === 429) {
          sawRateLimit = true;
          lastError = `Upstream rate limit (429) from ${host}`;
        } else {
          lastError = `Upstream HTTP ${response.status} from ${host}`;
        }

        if (!isRetryableStatus(response.status) || attempt === this.maxRetries) {
          if (response.status === 429 && this.rateLimitCooldownMs > 0) {
            const retryAfterMs = parseRetryAfterMs(response.headers.get('Retry-After'), this.now());
            const cooldownDuration = Math.min(
              Math.max(retryAfterMs ?? this.rateLimitCooldownMs, this.baseBackoffMs),
              60_000
            );
            this.hostCooldownUntilMs.set(host, this.now() + cooldownDuration);
          }
          break;
        }

        const retryAfterMs = parseRetryAfterMs(response.headers.get('Retry-After'), this.now());
        const backoffMs =
          retryAfterMs !== null
            ? Math.min(retryAfterMs, this.maxBackoffMs)
            : Math.min(this.baseBackoffMs * Math.pow(2, attempt), this.maxBackoffMs);
        if (backoffMs > 0) {
          await this.sleep(backoffMs);
        }
      } catch (err) {
        clearTimeout(timeoutHandle);
        const isAbort =
          err instanceof Error && (err.name === 'AbortError' || err.message.toLowerCase().includes('abort'));
        lastError = isAbort
          ? `Upstream timeout after ${this.timeoutMs}ms (${host})`
          : `Upstream network error (${host})`;

        if (attempt === this.maxRetries) {
          break;
        }
        const backoffMs = Math.min(this.baseBackoffMs * Math.pow(2, attempt), this.maxBackoffMs);
        if (backoffMs > 0) {
          await this.sleep(backoffMs);
        }
      }
    }

    return {
      ok: false,
      data: null,
      status: lastStatus,
      rateLimited: sawRateLimit,
      notFound: false,
      errorMessage: lastError,
    };
  }

  private async fetchSimplePrices(
    coinIds: string[]
  ): Promise<{ prices: Record<string, SimplePriceEntry>; degraded: boolean; warning: string | null }> {
    const uniqueIds = Array.from(new Set(coinIds.filter((id) => id.trim().length > 0))).sort();
    if (uniqueIds.length === 0) {
      return { prices: {}, degraded: false, warning: null };
    }

    const prices: Record<string, SimplePriceEntry> = {};
    const staleById = new Map<string, SimplePriceEntry | null>();
    const idsToFetch: string[] = [];

    await Promise.all(
      uniqueIds.map(async (coinId) => {
        const cacheKey = `${this.tier}:simple_price:${coinId}`;
        const cached = await this.cache.get<SimplePriceEntry | null>(cacheKey, true);
        if (cached.hit && !cached.stale) {
          if (cached.value) {
            prices[coinId] = cached.value;
          }
          return;
        }
        if (cached.hit && cached.stale) {
          staleById.set(coinId, cached.value);
        }
        idsToFetch.push(coinId);
      })
    );

    if (idsToFetch.length === 0) {
      return { prices, degraded: false, warning: null };
    }

    const { url, target } = this.endpointUrl('simple-price', { ids: idsToFetch });
    const res = await this.fetchJsonWithResilience<Record<string, SimplePriceEntry>>(url, target);
    if (res.ok && res.data && typeof res.data === 'object') {
      await Promise.all(
        idsToFetch.map(async (coinId) => {
          const entry = res.data?.[coinId] ?? null;
          if (entry) {
            prices[coinId] = entry;
          }
          await this.cache.set(`${this.tier}:simple_price:${coinId}`, entry, {
            ttlSeconds: entry ? TTL_SIMPLE_PRICE_SEC : TTL_UNTRACKED_TOKEN_SEC,
          });
        })
      );
      return { prices, degraded: false, warning: null };
    }

    let usedStale = false;
    for (const coinId of idsToFetch) {
      if (staleById.has(coinId)) {
        usedStale = true;
        const staleEntry = staleById.get(coinId);
        if (staleEntry) {
          prices[coinId] = staleEntry;
        }
      }
    }

    if (usedStale) {
      return {
        prices,
        degraded: true,
        warning: `${res.errorMessage ?? 'Simple price refresh failed'}; using cached reference price.`,
      };
    }

    return {
      prices,
      degraded: !res.notFound,
      warning: res.errorMessage,
    };
  }

  private async fetchOnchainTokensMulti(
    onchainMints: string[]
  ): Promise<{
    tokens: Map<string, ParsedOnchainTokenData>;
    degraded: boolean;
    warning: string | null;
  }> {
    const uniqueMints = Array.from(new Set(onchainMints.filter((m) => m.trim().length > 0)));
    const resultMap = new Map<string, ParsedOnchainTokenData>();
    if (uniqueMints.length === 0) {
      return { tokens: resultMap, degraded: false, warning: null };
    }

    const staleByMint = new Map<string, ParsedOnchainTokenData | null>();
    const mintsToFetch: string[] = [];

    await Promise.all(
      uniqueMints.map(async (mint) => {
        const cacheKey = `${this.tier}:token_onchain:${mint}`;
        const cached = await this.cache.get<ParsedOnchainTokenData | null>(cacheKey, true);
        if (cached.hit && !cached.stale) {
          if (cached.value) {
            resultMap.set(mint, cached.value);
          }
          return;
        }
        if (cached.hit && cached.stale) {
          staleByMint.set(mint, cached.value);
        }
        mintsToFetch.push(mint);
      })
    );

    if (mintsToFetch.length === 0) {
      return { tokens: resultMap, degraded: false, warning: null };
    }

    let degraded = false;
    const warnings: string[] = [];

    for (let i = 0; i < mintsToFetch.length; i += MAX_BATCH_MINTS) {
      const chunk = mintsToFetch.slice(i, i + MAX_BATCH_MINTS);
      const sortedChunk = [...chunk].sort();

      const { url, target } = this.endpointUrl('tokens-multi', { mints: sortedChunk });
      const res = await this.fetchJsonWithResilience<GeckoMultiTokensResponse>(url, target);

      if (res.ok && res.data) {
        const parsedChunk = this.parseMultiTokensResponse(res.data);
        await Promise.all(
          sortedChunk.map(async (mint) => {
            const cacheKey = `${this.tier}:token_onchain:${mint}`;
            const parsed = parsedChunk.get(mint) ?? null;
            if (parsed) {
              resultMap.set(mint, parsed);
              await this.cache.set(cacheKey, parsed, { ttlSeconds: TTL_MULTI_TOKEN_SEC });
            } else {
              await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
            }
          })
        );
      } else if (res.notFound) {
        // Token(s) not indexed on GeckoTerminal/CoinGecko Onchain — valid non-error state
        await Promise.all(
          sortedChunk.map((mint) =>
            this.cache.set(`${this.tier}:token_onchain:${mint}`, null, {
              ttlSeconds: TTL_UNTRACKED_TOKEN_SEC,
            })
          )
        );
      } else {
        degraded = true;
        let usedStale = false;
        for (const mint of sortedChunk) {
          if (staleByMint.has(mint)) {
            usedStale = true;
            const staleValue = staleByMint.get(mint);
            if (staleValue) {
              resultMap.set(mint, staleValue);
            }
          }
        }
        if (usedStale) {
          warnings.push(`${res.errorMessage ?? 'Token market lookup failed'}; using cached pool metrics.`);
        } else if (res.errorMessage) {
          warnings.push(res.errorMessage);
        }
      }
    }

    return {
      tokens: resultMap,
      degraded,
      warning: warnings.length > 0 ? warnings.join(' ') : null,
    };
  }

  private parseMultiTokensResponse(payload: GeckoMultiTokensResponse): Map<string, ParsedOnchainTokenData> {
    const nowMs = this.now();
    const poolsById = new Map<string, MarketPoolSummary>();
    for (const pool of payload.included ?? []) {
      const parsed = parsePoolResource(pool, nowMs);
      if (parsed) {
        if (pool.id) {
          poolsById.set(pool.id, parsed);
        }
        poolsById.set(`solana_${parsed.poolAddress}`, parsed);
        poolsById.set(parsed.poolAddress, parsed);
      }
    }

    const out = new Map<string, ParsedOnchainTokenData>();
    for (const token of payload.data ?? []) {
      const attrs = token.attributes;
      const address = parseNonEmptyString(attrs?.address) ?? stripSolanaPrefix(token.id);
      if (!address) {
        continue;
      }

      const poolRefs = token.relationships?.top_pools?.data ?? [];
      let largestPool: MarketPoolSummary | null = null;
      for (const ref of poolRefs) {
        const pool = ref.id ? poolsById.get(ref.id) : undefined;
        if (!pool) {
          continue;
        }
        if (
          !largestPool ||
          (pool.liquidityUsd ?? -1) > (largestPool.liquidityUsd ?? -1)
        ) {
          largestPool = pool;
        }
      }

      const tokenReserveUsd = parseNonNegativeNumber(attrs?.total_reserve_in_usd);
      const tokenVolume24hUsd = parseNonNegativeNumber(attrs?.volume_usd?.h24);

      out.set(address, {
        mint: address,
        symbol: parseNonEmptyString(attrs?.symbol),
        name: parseNonEmptyString(attrs?.name),
        priceUsd: parsePositivePrice(attrs?.price_usd),
        priceChange24hPct: largestPool?.priceChange24hPct ?? null,
        largestPoolAddress: largestPool?.poolAddress ?? null,
        largestPoolLiquidityUsd: largestPool?.liquidityUsd ?? tokenReserveUsd,
        poolCreatedAtIso: largestPool?.poolCreatedAtIso ?? null,
        volume24hUsd: tokenVolume24hUsd ?? largestPool?.volume24hUsd ?? null,
        recentTradeCount24h: largestPool?.recentTradeCount24h ?? null,
      });
    }

    return out;
  }

  private async fetchTokenInfo(
    onchainMint: string
  ): Promise<{ info: ParsedTokenInfo | null; degraded: boolean; warning: string | null }> {
    const cacheKey = `${this.tier}:token_info:${onchainMint}`;
    const cached = await this.cache.get<ParsedTokenInfo | null>(cacheKey, true);
    if (cached.hit && !cached.stale) {
      return { info: cached.value, degraded: false, warning: null };
    }

    const { url, target } = this.endpointUrl('token-info', { mint: onchainMint });
    const res = await this.fetchJsonWithResilience<GeckoTokenInfoResponse>(url, target);

    if (res.ok) {
      const attrs = res.data?.data?.attributes;
      if (!attrs) {
        await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
        return { info: null, degraded: false, warning: null };
      }
      const top10PctRaw = parseNonNegativeNumber(attrs.holders?.distribution_percentage?.top_10);
      const info: ParsedTokenInfo = {
        symbol: parseNonEmptyString(attrs.symbol),
        name: parseNonEmptyString(attrs.name),
        coingeckoCoinId: parseNonEmptyString(attrs.coingecko_coin_id),
        infoTop10HolderSharePct:
          top10PctRaw !== null ? roundTo2(Math.min(100, top10PctRaw)) : null,
      };
      await this.cache.set(cacheKey, info, { ttlSeconds: TTL_TOKEN_INFO_SEC });
      return { info, degraded: false, warning: null };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return { info: null, degraded: false, warning: null };
    }

    if (cached.hit && cached.stale) {
      return {
        info: cached.value,
        degraded: true,
        warning: `${res.errorMessage ?? 'Token info refresh failed'}; using cached metadata.`,
      };
    }

    return {
      info: null,
      degraded: true,
      warning: res.errorMessage,
    };
  }

  private async fetchProTopHolders(
    onchainMint: string
  ): Promise<{ top10HolderSharePct: number | null; degraded: boolean; warning: string | null }> {
    if (this.tier !== 'pro') {
      return { top10HolderSharePct: null, degraded: false, warning: null };
    }

    const cacheKey = `pro:top_holders:${onchainMint}`;
    const cached = await this.cache.get<number | null>(cacheKey, true);
    if (cached.hit && !cached.stale) {
      return { top10HolderSharePct: cached.value, degraded: false, warning: null };
    }

    const { url, target } = this.endpointUrl('top-holders', { mint: onchainMint });
    const res = await this.fetchJsonWithResilience<ProTopHoldersResponse>(url, target);

    if (res.ok) {
      const pct = res.data ? this.parseTop10HolderShare(res.data) : null;
      await this.cache.set(cacheKey, pct, {
        ttlSeconds: pct !== null ? TTL_HOLDERS_SEC : TTL_UNTRACKED_TOKEN_SEC,
      });
      return { top10HolderSharePct: pct, degraded: false, warning: null };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return { top10HolderSharePct: null, degraded: false, warning: null };
    }

    if (cached.hit && cached.stale) {
      return {
        top10HolderSharePct: cached.value,
        degraded: true,
        warning: `${res.errorMessage ?? 'Top holders refresh failed'}; using cached holder share.`,
      };
    }

    return {
      top10HolderSharePct: null,
      degraded: true,
      warning: res.errorMessage,
    };
  }

  private parseTop10HolderShare(payload: ProTopHoldersResponse): number | null {
    const rawData = payload.data;
    let percentages: number[] = [];

    if (Array.isArray(rawData)) {
      percentages = rawData
        .slice(0, 10)
        .map((entry) => parseNonNegativeNumber(entry?.attributes?.percentage ?? entry?.percentage))
        .filter((v): v is number => v !== null);
    } else if (rawData && typeof rawData === 'object' && Array.isArray(rawData.attributes?.holders)) {
      percentages = rawData.attributes.holders
        .slice(0, 10)
        .map((holder) => parseNonNegativeNumber(holder?.percentage))
        .filter((v): v is number => v !== null);
    }

    if (percentages.length === 0) {
      return null;
    }

    const sum = percentages.reduce((acc, pct) => acc + pct, 0);
    return roundTo2(Math.min(100, Math.max(0, sum)));
  }

  private async fetchProHoldersChart(
    onchainMint: string
  ): Promise<{ holdersChart: MarketHoldersPoint[]; degraded: boolean; warning: string | null }> {
    if (this.tier !== 'pro') {
      return { holdersChart: [], degraded: false, warning: null };
    }

    const cacheKey = `pro:holders_chart:${onchainMint}`;
    const cached = await this.cache.get<MarketHoldersPoint[]>(cacheKey, true);
    if (cached.hit && !cached.stale && cached.value) {
      return { holdersChart: cached.value, degraded: false, warning: null };
    }

    const { url, target } = this.endpointUrl('holders-chart', { mint: onchainMint });
    const res = await this.fetchJsonWithResilience<ProHoldersChartResponse>(url, target);

    if (res.ok) {
      const list = res.data?.data?.attributes?.token_holders_list ?? [];
      const points: MarketHoldersPoint[] = [];
      for (const item of list) {
        if (!Array.isArray(item) || item.length < 2) {
          continue;
        }
        const rawTs = parseFiniteNumber(item[0]);
        const count = parseNonNegativeNumber(item[1]);
        if (rawTs === null || count === null) {
          continue;
        }
        const timestampSec = rawTs > 1e12 ? Math.floor(rawTs / 1000) : Math.floor(rawTs);
        points.push({ timestampSec, holderCount: Math.round(count) });
      }
      points.sort((a, b) => a.timestampSec - b.timestampSec);
      await this.cache.set(cacheKey, points, {
        ttlSeconds: points.length > 0 ? TTL_HOLDERS_SEC : TTL_UNTRACKED_TOKEN_SEC,
      });
      return { holdersChart: points, degraded: false, warning: null };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, [], { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return { holdersChart: [], degraded: false, warning: null };
    }

    if (cached.hit && cached.stale && cached.value) {
      return {
        holdersChart: cached.value,
        degraded: true,
        warning: `${res.errorMessage ?? 'Holders chart refresh failed'}; using cached holder history.`,
      };
    }

    return {
      holdersChart: [],
      degraded: true,
      warning: res.errorMessage,
    };
  }

  /**
   * Fetch 24h hourly OHLCV candles for a Solana pool.
   * Never throws on upstream failure.
   */
  async getPoolOhlcv24h(poolAddress: string): Promise<PoolOhlcvResult> {
    const trimmed = poolAddress.trim();
    const cacheKey = `${this.tier}:pool_ohlcv:${trimmed}`;
    const cached = await this.cache.get<MarketOhlcvPoint[]>(cacheKey, true);
    if (cached.hit && !cached.stale && cached.value) {
      return {
        tier: this.tier,
        poolAddress: trimmed,
        ohlcv24h: cached.value,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    const { url, target } = this.endpointUrl('pool-ohlcv', { pool: trimmed });
    const res = await this.fetchJsonWithResilience<GeckoOhlcvResponse>(url, target);

    if (res.ok && res.data) {
      const rawList = res.data.data?.attributes?.ohlcv_list ?? [];
      const candles: MarketOhlcvPoint[] = [];
      for (const entry of rawList) {
        if (!Array.isArray(entry) || entry.length < 6) {
          continue;
        }
        const ts = parseFiniteNumber(entry[0]);
        const open = parseFiniteNumber(entry[1]);
        const high = parseFiniteNumber(entry[2]);
        const low = parseFiniteNumber(entry[3]);
        const close = parseFiniteNumber(entry[4]);
        const volumeUsd = parseNonNegativeNumber(entry[5]);
        if (
          ts !== null &&
          open !== null &&
          high !== null &&
          low !== null &&
          close !== null &&
          volumeUsd !== null
        ) {
          candles.push({
            timestampSec: ts > 1e12 ? Math.floor(ts / 1000) : Math.floor(ts),
            open,
            high,
            low,
            close,
            volumeUsd,
          });
        }
      }
      candles.sort((a, b) => a.timestampSec - b.timestampSec);
      await this.cache.set(cacheKey, candles, { ttlSeconds: TTL_POOL_OHLCV_SEC });
      return {
        tier: this.tier,
        poolAddress: trimmed,
        ohlcv24h: candles,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, [], { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return {
        tier: this.tier,
        poolAddress: trimmed,
        ohlcv24h: [],
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (cached.hit && cached.stale && cached.value) {
      return {
        tier: this.tier,
        poolAddress: trimmed,
        ohlcv24h: cached.value,
        degraded: true,
        warnings: [`${res.errorMessage ?? 'Pool OHLCV unavailable'}; serving cached 24h candles.`],
        attribution: this.attribution,
      };
    }

    return {
      tier: this.tier,
      poolAddress: trimmed,
      ohlcv24h: [],
      degraded: true,
      warnings: res.errorMessage ? [res.errorMessage] : ['Pool OHLCV temporarily unavailable.'],
      attribution: this.attribution,
    };
  }

  /**
   * Fetch recent trades for a Solana pool.
   * Never throws on upstream failure.
   */
  async getPoolRecentTrades(poolAddress: string): Promise<PoolTradesResult> {
    const trimmed = poolAddress.trim();
    const cacheKey = `${this.tier}:pool_trades:${trimmed}`;
    const cached = await this.cache.get<MarketTrade[]>(cacheKey, true);
    if (cached.hit && !cached.stale && cached.value) {
      return {
        tier: this.tier,
        poolAddress: trimmed,
        recentTrades: cached.value,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    const { url, target } = this.endpointUrl('pool-trades', { pool: trimmed });
    const res = await this.fetchJsonWithResilience<GeckoTradesResponse>(url, target);

    if (res.ok && res.data) {
      const trades: MarketTrade[] = [];
      for (const item of (res.data.data ?? []).slice(0, MAX_RECENT_TRADES)) {
        const attrs = item.attributes;
        if (!attrs) {
          continue;
        }
        const rawKind = parseNonEmptyString(attrs.kind)?.toLowerCase();
        const kind: MarketTrade['kind'] =
          rawKind === 'buy' || rawKind === 'sell' ? rawKind : 'unknown';

        const rawTs = parseNonEmptyString(attrs.block_timestamp);
        const parsedTs = rawTs ? Date.parse(rawTs) : Number.NaN;
        const blockTimestampIso = Number.isFinite(parsedTs)
          ? new Date(parsedTs).toISOString()
          : null;

        trades.push({
          txHash: parseNonEmptyString(attrs.tx_hash),
          blockTimestampIso,
          kind,
          volumeUsd: parseNonNegativeNumber(attrs.volume_in_usd),
          priceFromInUsd: parsePositivePrice(attrs.price_from_in_usd),
          priceToInUsd: parsePositivePrice(attrs.price_to_in_usd),
          fromTokenAmount:
            attrs.from_token_amount !== null && attrs.from_token_amount !== undefined
              ? String(attrs.from_token_amount)
              : null,
          toTokenAmount:
            attrs.to_token_amount !== null && attrs.to_token_amount !== undefined
              ? String(attrs.to_token_amount)
              : null,
        });
      }

      await this.cache.set(cacheKey, trades, { ttlSeconds: TTL_POOL_TRADES_SEC });
      return {
        tier: this.tier,
        poolAddress: trimmed,
        recentTrades: trades,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, [], { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return {
        tier: this.tier,
        poolAddress: trimmed,
        recentTrades: [],
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (cached.hit && cached.stale && cached.value) {
      return {
        tier: this.tier,
        poolAddress: trimmed,
        recentTrades: cached.value,
        degraded: true,
        warnings: [`${res.errorMessage ?? 'Pool trades unavailable'}; serving cached trades.`],
        attribution: this.attribution,
      };
    }

    return {
      tier: this.tier,
      poolAddress: trimmed,
      recentTrades: [],
      degraded: true,
      warnings: res.errorMessage ? [res.errorMessage] : ['Pool trades temporarily unavailable.'],
      attribution: this.attribution,
    };
  }

  /**
   * Search Solana pools by mint, symbol, or pair query.
   * Never throws on upstream failure.
   */
  async searchPools(query: string): Promise<PoolSearchResult> {
    const trimmed = query.trim();
    if (!trimmed) {
      return {
        tier: this.tier,
        query: '',
        pools: [],
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    const cacheKey = `${this.tier}:search_pools:${trimmed.toLowerCase()}`;
    const cached = await this.cache.get<MarketPoolSummary[]>(cacheKey, true);
    if (cached.hit && !cached.stale && cached.value) {
      return {
        tier: this.tier,
        query: trimmed,
        pools: cached.value,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    const { url, target } = this.endpointUrl('search-pools', { query: trimmed });
    const res = await this.fetchJsonWithResilience<GeckoSearchPoolsResponse>(url, target);

    if (res.ok && res.data) {
      const nowMs = this.now();
      const pools = (res.data.data ?? [])
        .map((pool) => parsePoolResource(pool, nowMs))
        .filter((p): p is MarketPoolSummary => p !== null)
        .sort((a, b) => (b.liquidityUsd ?? -1) - (a.liquidityUsd ?? -1));

      await this.cache.set(cacheKey, pools, { ttlSeconds: TTL_SEARCH_POOLS_SEC });
      return {
        tier: this.tier,
        query: trimmed,
        pools,
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (res.notFound) {
      await this.cache.set(cacheKey, [], { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
      return {
        tier: this.tier,
        query: trimmed,
        pools: [],
        degraded: false,
        warnings: [],
        attribution: this.attribution,
      };
    }

    if (cached.hit && cached.stale && cached.value) {
      return {
        tier: this.tier,
        query: trimmed,
        pools: cached.value,
        degraded: true,
        warnings: [`${res.errorMessage ?? 'Pool search unavailable'}; serving cached pools.`],
        attribution: this.attribution,
      };
    }

    return {
      tier: this.tier,
      query: trimmed,
      pools: [],
      degraded: true,
      warnings: res.errorMessage ? [res.errorMessage] : ['Pool search temporarily unavailable.'],
      attribution: this.attribution,
    };
  }

  private parseGeckoPoolDetail(
    payload: GeckoPoolDetailResponse,
    dex: SupportedPoolDex,
    requestedPool: string,
    resolvedBy: 'coingecko-pro' | 'geckoterminal'
  ): { mapping: ResolvedPoolMapping; poolSummary: MarketPoolSummary | null } | null {
    const pool = payload.data;
    if (!pool) {
      return null;
    }

    const includedById = new Map<string, GeckoIncludedTokenResource>();
    for (const item of payload.included ?? []) {
      if (item.id) {
        includedById.set(item.id, item);
      }
      const addr = parseNonEmptyString(item.attributes?.address);
      if (addr) {
        includedById.set(addr, item);
        includedById.set(`solana_${addr}`, item);
      }
    }

    const baseRefId = pool.relationships?.base_token?.data?.id;
    const baseToken = baseRefId
      ? includedById.get(baseRefId) ?? includedById.get(stripSolanaPrefix(baseRefId) ?? '')
      : undefined;
    const baseMint =
      parseNonEmptyString(baseToken?.attributes?.address) ?? stripSolanaPrefix(baseRefId);
    if (!baseMint || !isValidSolanaAddress(baseMint)) {
      return null;
    }

    const quoteRefId = pool.relationships?.quote_token?.data?.id;
    const quoteToken = quoteRefId
      ? includedById.get(quoteRefId) ?? includedById.get(stripSolanaPrefix(quoteRefId) ?? '')
      : undefined;
    const rawQuoteMint =
      parseNonEmptyString(quoteToken?.attributes?.address) ?? stripSolanaPrefix(quoteRefId);
    const quoteMint = rawQuoteMint && isValidSolanaAddress(rawQuoteMint) ? rawQuoteMint : null;

    const poolSummary = parsePoolResource(pool, this.now());
    const canonicalPool =
      parseNonEmptyString(pool.attributes?.address) ??
      stripSolanaPrefix(pool.id) ??
      requestedPool;

    return {
      mapping: {
        dex,
        poolAddress: canonicalPool,
        baseMint,
        symbol: parseNonEmptyString(baseToken?.attributes?.symbol),
        name: parseNonEmptyString(baseToken?.attributes?.name),
        quoteMint,
        quoteSymbol: parseNonEmptyString(quoteToken?.attributes?.symbol),
        quoteName: parseNonEmptyString(quoteToken?.attributes?.name),
        poolName: parseNonEmptyString(pool.attributes?.name),
        dexId: parseNonEmptyString(pool.relationships?.dex?.data?.id),
        resolvedBy,
      },
      poolSummary,
    };
  }

  private parseDexScreenerPair(
    payload: DexScreenerPairResponse,
    requestedPool: string
  ): ResolvedPoolMapping | null {
    const candidates: DexScreenerPair[] = [];
    if (payload.pair) {
      candidates.push(payload.pair);
    }
    if (Array.isArray(payload.pairs)) {
      candidates.push(...payload.pairs);
    }

    const match = candidates.find((pair) => {
      if (!pair) {
        return false;
      }
      const chain = parseNonEmptyString(pair.chainId)?.toLowerCase();
      if (chain && chain !== 'solana') {
        return false;
      }
      const baseAddr = parseNonEmptyString(pair.baseToken?.address);
      return Boolean(baseAddr && isValidSolanaAddress(baseAddr));
    });

    if (!match) {
      return null;
    }

    const baseMint = parseNonEmptyString(match.baseToken?.address)!;
    const rawQuoteMint = parseNonEmptyString(match.quoteToken?.address);
    const quoteMint = rawQuoteMint && isValidSolanaAddress(rawQuoteMint) ? rawQuoteMint : null;
    const symbol = parseNonEmptyString(match.baseToken?.symbol);
    const name = parseNonEmptyString(match.baseToken?.name);
    const quoteSymbol = parseNonEmptyString(match.quoteToken?.symbol);
    const quoteName = parseNonEmptyString(match.quoteToken?.name);
    const poolName = symbol && quoteSymbol ? `${symbol} / ${quoteSymbol}` : null;

    return {
      dex: 'dexscreener',
      poolAddress: parseNonEmptyString(match.pairAddress) ?? requestedPool,
      baseMint,
      symbol,
      name,
      quoteMint,
      quoteSymbol,
      quoteName,
      poolName,
      dexId: parseNonEmptyString(match.dexId),
      resolvedBy: 'dexscreener',
    };
  }

  /**
   * Resolve a DexScreener or GeckoTerminal Solana pool address / URL to its exact
   * base token mint and immediately return normalized CoinGecko Market Quality.
   *
   * Upstream priority:
   *   1. Tiered cache (`memory` -> `caches.default` -> `KV`) for pool -> mint mapping
   *   2. CoinGecko Pro `/onchain/networks/solana/pools/:pool` (when `COINGECKO_API_KEY` set)
   *      or GeckoTerminal Public `/networks/solana/pools/:pool`
   *   3. DexScreener Public `/latest/dex/pairs/solana/:pair` ONLY if step 2 returns 404
   *      for a DexScreener pair.
   *
   * Never coerces missing/zero prices to `$0.00` and always attaches CoinGecko attribution.
   */
  async resolvePoolToToken(options: PoolResolveOptions): Promise<PoolResolveResult> {
    let dex: SupportedPoolDex;
    let poolAddress: string;

    if (options.url && options.url.trim().length > 0) {
      const parsed = parsePoolUrl(options.url);
      if (!parsed) {
        throw new Error(
          'Unsupported pool URL. Expected https://dexscreener.com/solana/<pair> or https://geckoterminal.com/solana/pools/<pool>.'
        );
      }
      dex = parsed.dex;
      poolAddress = parsed.poolAddress;
    } else {
      const trimmedPool = (options.poolAddress ?? '').trim();
      if (!isValidSolanaAddress(trimmedPool)) {
        throw new Error('Pool address must be a valid Base58 Solana public key.');
      }
      dex = options.dex ?? 'geckoterminal';
      poolAddress = trimmedPool;
    }

    const cacheKey = `${this.tier}:pool_resolve:${dex}:${poolAddress}`;
    const cached = await this.cache.get<ResolvedPoolMapping | null>(cacheKey, true);

    let mapping: ResolvedPoolMapping | null = null;
    let geckoPoolSummary: MarketPoolSummary | null = null;
    let fromCache = false;
    let degraded = false;
    const warnings: string[] = [];

    if (cached.hit && !cached.stale) {
      fromCache = true;
      mapping = cached.value;
      if (!mapping) {
        return {
          found: false,
          dex,
          poolAddress,
          resolvedBy: null,
          cached: true,
          mint: null,
          symbol: null,
          name: null,
          quoteMint: null,
          quoteSymbol: null,
          poolName: null,
          tier: this.tier,
          marketQuality: null,
          token: null,
          degraded: false,
          warnings: [],
          attribution: this.attribution,
        };
      }
    } else {
      const { url, target } = this.endpointUrl('pool-detail', { pool: poolAddress });
      const geckoRes = await this.fetchJsonWithResilience<GeckoPoolDetailResponse>(url, target);
      const geckoSource: 'coingecko-pro' | 'geckoterminal' =
        this.tier === 'pro' ? 'coingecko-pro' : 'geckoterminal';

      if (geckoRes.ok && geckoRes.data) {
        const parsed = this.parseGeckoPoolDetail(geckoRes.data, dex, poolAddress, geckoSource);
        if (parsed) {
          mapping = parsed.mapping;
          geckoPoolSummary = parsed.poolSummary;
          await this.cache.set(cacheKey, mapping, {
            ttlSeconds: TTL_POOL_RESOLUTION_SEC,
            staleTtlSeconds: STALE_TTL_POOL_RESOLUTION_SEC,
          });
        } else {
          await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
        }
      } else if (geckoRes.notFound) {
        // DexScreener public fallback ONLY when GeckoTerminal/CoinGecko returns 404 for a DexScreener pair
        if (dex === 'dexscreener') {
          const dexUrl = `${DEXSCREENER_PUBLIC_BASE}/pairs/solana/${encodeURIComponent(poolAddress)}`;
          const dexRes = await this.fetchJsonWithResilience<DexScreenerPairResponse>(
            dexUrl,
            'dexscreener'
          );

          if (dexRes.ok && dexRes.data) {
            const parsed = this.parseDexScreenerPair(dexRes.data, poolAddress);
            if (parsed) {
              mapping = parsed;
              await this.cache.set(cacheKey, mapping, {
                ttlSeconds: TTL_POOL_RESOLUTION_SEC,
                staleTtlSeconds: STALE_TTL_POOL_RESOLUTION_SEC,
              });
            } else {
              await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
            }
          } else if (dexRes.notFound) {
            await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
          } else {
            degraded = true;
            if (cached.hit && cached.stale && cached.value) {
              mapping = cached.value;
              fromCache = true;
              warnings.push(
                `${dexRes.errorMessage ?? 'DexScreener fallback failed'}; using cached pool mapping.`
              );
            } else if (dexRes.errorMessage) {
              warnings.push(dexRes.errorMessage);
            }
          }
        } else {
          await this.cache.set(cacheKey, null, { ttlSeconds: TTL_UNTRACKED_TOKEN_SEC });
        }
      } else {
        degraded = true;
        if (cached.hit && cached.stale && cached.value) {
          mapping = cached.value;
          fromCache = true;
          warnings.push(
            `${geckoRes.errorMessage ?? 'Pool resolution refresh failed'}; using cached pool mapping.`
          );
        } else if (geckoRes.errorMessage) {
          warnings.push(geckoRes.errorMessage);
        }
      }
    }

    if (!mapping) {
      return {
        found: false,
        dex,
        poolAddress,
        resolvedBy: null,
        cached: fromCache,
        mint: null,
        symbol: null,
        name: null,
        quoteMint: null,
        quoteSymbol: null,
        poolName: null,
        tier: this.tier,
        marketQuality: null,
        token: null,
        degraded,
        warnings,
        attribution: this.attribution,
      };
    }

    const enrichedToken = await this.getTokenMarketQuality(mapping.baseMint, {
      includeTokenInfo: true,
      includePoolDetails: options.includePoolDetails ?? false,
      includeHolderAnalytics: options.includeHolderAnalytics ?? this.tier === 'pro',
    });

    // Preserve missing-price honesty: only fill missing market metrics from CoinGecko/GeckoTerminal
    // pool data (never fabricating $0.00 and never attributing third-party DexScreener prices as CoinGecko).
    const mergedToken = this.assembleMarketQuality({
      mint: mapping.baseMint,
      symbol: enrichedToken.symbol ?? mapping.symbol,
      name: enrichedToken.name ?? mapping.name,
      referencePriceUsd:
        enrichedToken.referencePriceUsd ?? geckoPoolSummary?.baseTokenPriceUsd ?? null,
      priceChange24hPct:
        enrichedToken.priceChange24hPct ?? geckoPoolSummary?.priceChange24hPct ?? null,
      largestPoolAddress:
        enrichedToken.largestPoolAddress ?? geckoPoolSummary?.poolAddress ?? null,
      largestPoolLiquidityUsd:
        enrichedToken.largestPoolLiquidityUsd ?? geckoPoolSummary?.liquidityUsd ?? null,
      poolCreatedAtIso:
        enrichedToken.poolCreatedAtIso ?? geckoPoolSummary?.poolCreatedAtIso ?? null,
      volume24hUsd: enrichedToken.volume24hUsd ?? geckoPoolSummary?.volume24hUsd ?? null,
      top10HolderSharePct: enrichedToken.top10HolderSharePct,
      recentTradeCount24h:
        enrichedToken.recentTradeCount24h ?? geckoPoolSummary?.recentTradeCount24h ?? null,
      recentTrades: enrichedToken.recentTrades,
      ohlcv24h: enrichedToken.ohlcv24h,
      holdersChart: enrichedToken.holdersChart,
      degraded: degraded || enrichedToken.degraded,
      warnings: [...warnings, ...enrichedToken.warnings],
      sourceCluster: 'mainnet-beta',
    });

    const contractMarketQuality = toContractMarketQuality(mergedToken);

    return {
      found: true,
      dex,
      poolAddress: mapping.poolAddress,
      resolvedBy: mapping.resolvedBy,
      cached: fromCache,
      mint: mapping.baseMint,
      symbol: mergedToken.symbol,
      name: mergedToken.name,
      quoteMint: mapping.quoteMint,
      quoteSymbol: mapping.quoteSymbol,
      poolName: mapping.poolName,
      tier: this.tier,
      marketQuality: contractMarketQuality,
      token: mergedToken,
      degraded: mergedToken.degraded,
      warnings: mergedToken.warnings,
      attribution: this.attribution,
    };
  }

  /**
   * Build an `EnrichedMarketQualityInfo` enforcing the missing-price honesty invariant.
   */
  private assembleMarketQuality(params: {
    mint: string;
    symbol: string | null;
    name: string | null;
    referencePriceUsd: number | null;
    priceChange24hPct: number | null;
    largestPoolAddress: string | null;
    largestPoolLiquidityUsd: number | null;
    poolCreatedAtIso: string | null;
    volume24hUsd: number | null;
    top10HolderSharePct: number | null;
    recentTradeCount24h: number | null;
    recentTrades: MarketTrade[];
    ohlcv24h: MarketOhlcvPoint[];
    holdersChart: MarketHoldersPoint[];
    degraded: boolean;
    warnings: string[];
    sourceCluster?: SolanaCluster;
  }): EnrichedMarketQualityInfo {
    const nowMs = this.now();
    const validPrice = parsePositivePrice(params.referencePriceUsd);
    const priceUnavailableReason = validPrice === null ? PRICE_UNAVAILABLE_MESSAGE : null;
    const priceStatusMessage =
      validPrice === null
        ? PRICE_UNAVAILABLE_MESSAGE
        : this.tier === 'pro'
          ? 'CoinGecko Pro reference price'
          : 'CoinGecko reference price';

    const age = computePoolAge(params.poolCreatedAtIso, nowMs);

    return {
      mint: params.mint,
      symbol: params.symbol,
      name: params.name,
      referencePriceUsd: validPrice,
      priceUnavailableReason,
      priceStatusMessage,
      priceChange24hPct: params.priceChange24hPct,
      largestPoolAddress: params.largestPoolAddress,
      largestPoolLiquidityUsd: params.largestPoolLiquidityUsd,
      poolAgeHours: age.poolAgeHours,
      poolAgeDays: age.poolAgeDays,
      poolCreatedAtIso: age.poolCreatedAtIso,
      volume24hUsd: params.volume24hUsd,
      top10HolderSharePct: params.top10HolderSharePct,
      recentTradeCount24h: params.recentTradeCount24h,
      recentTrades: params.recentTrades,
      ohlcv24h: params.ohlcv24h,
      holdersChart: params.holdersChart,
      dataTier: this.tier,
      sourceCluster: params.sourceCluster ?? 'mainnet-beta',
      fetchedAtIso: new Date(nowMs).toISOString(),
      attribution: this.attribution,
      degraded: params.degraded,
      warnings: Array.from(new Set(params.warnings.filter((w) => w.trim().length > 0))),
    };
  }

  /**
   * Batch market quality lookup for up to 30+ Solana mints (chunked in groups of 30).
   * Always returns an entry for every requested mint — never throws on upstream errors.
   */
  async getTokensMarketQuality(
    mints: string[],
    options: BatchLookupOptions = {}
  ): Promise<Record<string, EnrichedMarketQualityInfo>> {
    const cleanedMints = Array.from(
      new Set(mints.map((m) => m.trim()).filter((m) => m.length > 0))
    );
    if (cleanedMints.length === 0) {
      return {};
    }

    const includePoolDetails = options.includePoolDetails ?? false;
    const includeTokenInfo = options.includeTokenInfo ?? false;
    const includeHolderAnalytics =
      options.includeHolderAnalytics ??
      (this.tier === 'pro' && cleanedMints.length <= MAX_AUTO_HOLDER_BATCH);

    const onchainMints = cleanedMints.map(
      (mint) => CANONICAL_SOLANA_MINTS[mint]?.onchainMint ?? mint
    );
    const canonicalCoinIds = cleanedMints
      .map((mint) => CANONICAL_SOLANA_MINTS[mint]?.coinId)
      .filter((id): id is string => Boolean(id));

    const [simplePriceRes, multiTokenRes] = await Promise.all([
      this.fetchSimplePrices(canonicalCoinIds),
      this.fetchOnchainTokensMulti(onchainMints),
    ]);

    const entries = await Promise.all(
      cleanedMints.map(async (mint): Promise<[string, EnrichedMarketQualityInfo]> => {
        const canonical = CANONICAL_SOLANA_MINTS[mint];
        const onchainMint = canonical?.onchainMint ?? mint;
        const onchain = multiTokenRes.tokens.get(onchainMint);
        const simple = canonical ? simplePriceRes.prices[canonical.coinId] : undefined;

        const warnings: string[] = [];
        let degraded = false;
        if (multiTokenRes.degraded) {
          degraded = true;
          if (multiTokenRes.warning) {
            warnings.push(multiTokenRes.warning);
          }
        }
        if (canonical && simplePriceRes.degraded) {
          degraded = true;
          if (simplePriceRes.warning) {
            warnings.push(simplePriceRes.warning);
          }
        }

        let symbol = onchain?.symbol ?? canonical?.symbol ?? null;
        let name = onchain?.name ?? canonical?.name ?? null;
        let referencePriceUsd =
          parsePositivePrice(simple?.usd) ?? onchain?.priceUsd ?? null;
        let priceChange24hPct =
          parseFiniteNumber(simple?.usd_24h_change) ?? onchain?.priceChange24hPct ?? null;
        let volume24hUsd =
          onchain?.volume24hUsd ?? parseNonNegativeNumber(simple?.usd_24h_vol) ?? null;
        let largestPoolAddress = onchain?.largestPoolAddress ?? null;
        let largestPoolLiquidityUsd = onchain?.largestPoolLiquidityUsd ?? null;
        let poolCreatedAtIso = onchain?.poolCreatedAtIso ?? null;
        let recentTradeCount24h = onchain?.recentTradeCount24h ?? null;
        let top10HolderSharePct: number | null = null;
        let recentTrades: MarketTrade[] = [];
        let ohlcv24h: MarketOhlcvPoint[] = [];
        let holdersChart: MarketHoldersPoint[] = [];

        // Optional /tokens/:mint/info lookup
        let tokenInfo: ParsedTokenInfo | null = null;
        if (includeTokenInfo) {
          const infoRes = await this.fetchTokenInfo(onchainMint);
          tokenInfo = infoRes.info;
          if (infoRes.degraded) {
            degraded = true;
            if (infoRes.warning) {
              warnings.push(infoRes.warning);
            }
          }
          if (tokenInfo) {
            symbol = symbol ?? tokenInfo.symbol;
            name = name ?? tokenInfo.name;
            if (referencePriceUsd === null && tokenInfo.coingeckoCoinId) {
              const fallbackSimple = await this.fetchSimplePrices([tokenInfo.coingeckoCoinId]);
              const entry = fallbackSimple.prices[tokenInfo.coingeckoCoinId];
              referencePriceUsd = parsePositivePrice(entry?.usd);
              priceChange24hPct =
                priceChange24hPct ?? parseFiniteNumber(entry?.usd_24h_change);
              volume24hUsd = volume24hUsd ?? parseNonNegativeNumber(entry?.usd_24h_vol);
              if (fallbackSimple.degraded) {
                degraded = true;
                if (fallbackSimple.warning) {
                  warnings.push(fallbackSimple.warning);
                }
              }
            }
          }
        }

        // Fallback to /search/pools when pool details are requested and tokens/multi had no top_pools
        if (includePoolDetails && !largestPoolAddress) {
          const searchRes = await this.searchPools(onchainMint);
          if (searchRes.degraded) {
            degraded = true;
            warnings.push(...searchRes.warnings);
          }
          const bestPool = searchRes.pools[0];
          if (bestPool) {
            largestPoolAddress = bestPool.poolAddress;
            largestPoolLiquidityUsd = largestPoolLiquidityUsd ?? bestPool.liquidityUsd;
            poolCreatedAtIso = poolCreatedAtIso ?? bestPool.poolCreatedAtIso;
            volume24hUsd = volume24hUsd ?? bestPool.volume24hUsd;
            priceChange24hPct = priceChange24hPct ?? bestPool.priceChange24hPct;
            recentTradeCount24h = recentTradeCount24h ?? bestPool.recentTradeCount24h;
          }
        }

        // Parallel secondary fetches: pool OHLCV + pool trades + Pro holder analytics
        const [ohlcvRes, tradesRes, topHoldersRes, holdersChartRes] = await Promise.all([
          includePoolDetails && largestPoolAddress
            ? this.getPoolOhlcv24h(largestPoolAddress)
            : Promise.resolve(null),
          includePoolDetails && largestPoolAddress
            ? this.getPoolRecentTrades(largestPoolAddress)
            : Promise.resolve(null),
          includeHolderAnalytics && this.tier === 'pro'
            ? this.fetchProTopHolders(onchainMint)
            : Promise.resolve(null),
          includeHolderAnalytics && includePoolDetails && this.tier === 'pro'
            ? this.fetchProHoldersChart(onchainMint)
            : Promise.resolve(null),
        ]);

        if (ohlcvRes) {
          ohlcv24h = ohlcvRes.ohlcv24h;
          if (ohlcvRes.degraded) {
            degraded = true;
            warnings.push(...ohlcvRes.warnings);
          }
        }

        if (tradesRes) {
          recentTrades = tradesRes.recentTrades;
          if (tradesRes.degraded) {
            degraded = true;
            warnings.push(...tradesRes.warnings);
          }
        }

        if (topHoldersRes) {
          top10HolderSharePct =
            topHoldersRes.top10HolderSharePct ??
            (this.tier === 'pro' ? tokenInfo?.infoTop10HolderSharePct ?? null : null);
          if (topHoldersRes.degraded) {
            degraded = true;
            if (topHoldersRes.warning) {
              warnings.push(topHoldersRes.warning);
            }
          }
        }

        if (holdersChartRes) {
          holdersChart = holdersChartRes.holdersChart;
          if (holdersChartRes.degraded) {
            degraded = true;
            if (holdersChartRes.warning) {
              warnings.push(holdersChartRes.warning);
            }
          }
        }

        const assembled = this.assembleMarketQuality({
          mint,
          symbol,
          name,
          referencePriceUsd,
          priceChange24hPct,
          largestPoolAddress,
          largestPoolLiquidityUsd,
          poolCreatedAtIso,
          volume24hUsd,
          top10HolderSharePct,
          recentTradeCount24h,
          recentTrades,
          ohlcv24h,
          holdersChart,
          degraded,
          warnings,
          sourceCluster: 'mainnet-beta',
        });

        return [mint, assembled];
      })
    );

    const output: Record<string, EnrichedMarketQualityInfo> = {};
    for (const [mint, info] of entries) {
      output[mint] = info;
    }
    return output;
  }

  /**
   * Rich single-token market quality lookup (includes token info, 24h OHLCV,
   * recent trades, and Pro/Analyst top holders + holders chart when configured).
   * Never throws on upstream failure.
   */
  async getTokenMarketQuality(
    mint: string,
    options: TokenLookupOptions = {}
  ): Promise<EnrichedMarketQualityInfo> {
    const trimmed = mint.trim();
    const results = await this.getTokensMarketQuality([trimmed], {
      includeTokenInfo: options.includeTokenInfo ?? true,
      includePoolDetails: options.includePoolDetails ?? true,
      includeHolderAnalytics: options.includeHolderAnalytics ?? this.tier === 'pro',
    });

    const found = results[trimmed];
    if (found) {
      return found;
    }

    return this.assembleMarketQuality({
      mint: trimmed,
      symbol: null,
      name: null,
      referencePriceUsd: null,
      priceChange24hPct: null,
      largestPoolAddress: null,
      largestPoolLiquidityUsd: null,
      poolCreatedAtIso: null,
      volume24hUsd: null,
      top10HolderSharePct: null,
      recentTradeCount24h: null,
      recentTrades: [],
      ohlcv24h: [],
      holdersChart: [],
      degraded: false,
      warnings: [],
    });
  }
}

export function createMarketDataProvider(
  env?: WorkerEnv & CacheableEnv,
  options?: MarketDataProviderOptions
): MarketDataProvider {
  return new MarketDataProvider(env, options);
}
