/**
 * Tiered cache service for Gatolana MarketDataProvider.
 *
 * Read/write hierarchy:
 *   1. Isolate-local bounded in-memory map (sub-ms, protects against burst duplicates)
 *   2. Cloudflare Edge Cache (`caches.default`) when running in Workers runtime
 *   3. Optional Workers KV namespace fallback (`MARKET_CACHE_KV`) if configured
 *
 * Supports fresh TTL + extended stale TTL so upstream 429s or timeouts can
 * degrade gracefully to recently cached data without crashing review flows.
 *
 * Cache keys MUST NEVER contain API keys or secrets.
 */

export interface MarketKvNamespace {
  get(key: string, type?: 'text' | 'json'): Promise<string | unknown | null>;
  put(key: string, value: string, options?: { expirationTtl?: number }): Promise<void>;
}

export interface MarketCacheEnvelope<T> {
  value: T;
  storedAtMs: number;
  freshUntilMs: number;
  staleUntilMs: number;
}

export interface CacheLookupResult<T> {
  hit: boolean;
  stale: boolean;
  source: 'memory' | 'edge' | 'kv' | null;
  value: T | null;
  storedAtMs: number | null;
}

export interface CacheSetOptions {
  /** Fresh lifetime in seconds. */
  ttlSeconds: number;
  /** Extended stale lifetime in seconds for graceful fallback on upstream errors. */
  staleTtlSeconds?: number;
}

export interface MarketCacheOptions {
  /** Override Cloudflare Edge Cache (defaults to `caches.default` when available). */
  edgeCache?: Cache | null;
  /** Optional Workers KV namespace fallback. */
  kv?: MarketKvNamespace | null;
  /** Disable automatic detection of global `caches.default` (useful in isolated tests). */
  disableDefaultEdgeCache?: boolean;
  /** Custom clock for deterministic testing. */
  now?: () => number;
  /** Maximum in-memory entries per cache instance. */
  maxMemoryEntries?: number;
  /** Logical namespace prefix for cache keys. */
  keyPrefix?: string;
}

export interface CacheableEnv {
  MARKET_CACHE_KV?: MarketKvNamespace;
  GATOLANA_KV?: MarketKvNamespace;
}

const EDGE_CACHE_ORIGIN = 'https://cache.gatolana.internal';
const DEFAULT_MAX_MEMORY_ENTRIES = 500;
const MIN_KV_TTL_SECONDS = 60;

export function getDefaultEdgeCache(): Cache | null {
  try {
    const globalCaches = (globalThis as { caches?: { default?: Cache } }).caches;
    if (
      globalCaches &&
      globalCaches.default &&
      typeof globalCaches.default.match === 'function' &&
      typeof globalCaches.default.put === 'function'
    ) {
      return globalCaches.default;
    }
  } catch {
    // Non-Workers runtime or restricted environment
  }
  return null;
}

export function extractMarketKv(env: unknown): MarketKvNamespace | null {
  if (!env || typeof env !== 'object') {
    return null;
  }
  const cacheEnv = env as CacheableEnv;
  const candidate = cacheEnv.MARKET_CACHE_KV ?? cacheEnv.GATOLANA_KV;
  if (
    candidate &&
    typeof candidate.get === 'function' &&
    typeof candidate.put === 'function'
  ) {
    return candidate;
  }
  return null;
}

function isEnvelope<T>(raw: unknown): raw is MarketCacheEnvelope<T> {
  if (!raw || typeof raw !== 'object') {
    return false;
  }
  const record = raw as Record<string, unknown>;
  return (
    'value' in record &&
    typeof record.storedAtMs === 'number' &&
    typeof record.freshUntilMs === 'number' &&
    typeof record.staleUntilMs === 'number'
  );
}

export class MarketCache {
  private readonly edgeCache: Cache | null;
  private readonly kv: MarketKvNamespace | null;
  private readonly memory = new Map<string, MarketCacheEnvelope<unknown>>();
  private readonly now: () => number;
  private readonly maxMemoryEntries: number;
  private readonly keyPrefix: string;

  constructor(options: MarketCacheOptions = {}) {
    this.edgeCache =
      options.edgeCache !== undefined
        ? options.edgeCache
        : options.disableDefaultEdgeCache
          ? null
          : getDefaultEdgeCache();
    this.kv = options.kv ?? null;
    this.now = options.now ?? (() => Date.now());
    this.maxMemoryEntries = Math.max(1, options.maxMemoryEntries ?? DEFAULT_MAX_MEMORY_ENTRIES);
    this.keyPrefix = options.keyPrefix ?? 'gatolana:market:v1';
  }

  private fullKey(key: string): string {
    return `${this.keyPrefix}:${key}`;
  }

  private edgeRequest(key: string): Request {
    const encoded = encodeURIComponent(this.fullKey(key));
    return new Request(`${EDGE_CACHE_ORIGIN}/v1/${encoded}`, {
      method: 'GET',
    });
  }

  private setMemory<T>(fullKey: string, envelope: MarketCacheEnvelope<T>): void {
    if (this.memory.has(fullKey)) {
      this.memory.delete(fullKey);
    } else if (this.memory.size >= this.maxMemoryEntries) {
      const oldestKey = this.memory.keys().next().value;
      if (oldestKey !== undefined) {
        this.memory.delete(oldestKey);
      }
    }
    this.memory.set(fullKey, envelope);
  }

  private evaluateEnvelope<T>(
    envelope: MarketCacheEnvelope<T>,
    source: 'memory' | 'edge' | 'kv',
    allowStale: boolean
  ): CacheLookupResult<T> | null {
    const currentMs = this.now();
    if (currentMs <= envelope.freshUntilMs) {
      return {
        hit: true,
        stale: false,
        source,
        value: envelope.value,
        storedAtMs: envelope.storedAtMs,
      };
    }
    if (allowStale && currentMs <= envelope.staleUntilMs) {
      return {
        hit: true,
        stale: true,
        source,
        value: envelope.value,
        storedAtMs: envelope.storedAtMs,
      };
    }
    return null;
  }

  /**
   * Look up a cached entry.
   * When `allowStale` is true, expired-but-within-stale-window entries are returned
   * with `stale: true` so callers can attempt a refresh and fall back cleanly.
   */
  async get<T>(key: string, allowStale = false): Promise<CacheLookupResult<T>> {
    const fk = this.fullKey(key);
    const currentMs = this.now();

    // 1. Isolate-local memory cache
    const memEntry = this.memory.get(fk) as MarketCacheEnvelope<T> | undefined;
    if (memEntry) {
      const evaluated = this.evaluateEnvelope(memEntry, 'memory', allowStale);
      if (evaluated) {
        return evaluated;
      }
      if (currentMs > memEntry.staleUntilMs) {
        this.memory.delete(fk);
      }
    }

    // 2. Cloudflare Edge Cache (`caches.default`)
    if (this.edgeCache) {
      try {
        const edgeRes = await this.edgeCache.match(this.edgeRequest(key));
        if (edgeRes) {
          const parsed: unknown = await edgeRes.json();
          if (isEnvelope<T>(parsed)) {
            const evaluated = this.evaluateEnvelope(parsed, 'edge', allowStale);
            if (evaluated) {
              this.setMemory(fk, parsed);
              return evaluated;
            }
          }
        }
      } catch {
        // Edge cache read errors must never break market lookups
      }
    }

    // 3. Optional KV fallback
    if (this.kv) {
      try {
        const raw = await this.kv.get(fk, 'text');
        if (typeof raw === 'string' && raw.length > 0) {
          const parsed: unknown = JSON.parse(raw);
          if (isEnvelope<T>(parsed)) {
            const evaluated = this.evaluateEnvelope(parsed, 'kv', allowStale);
            if (evaluated) {
              this.setMemory(fk, parsed);
              return evaluated;
            }
          }
        }
      } catch {
        // KV read errors must never break market lookups
      }
    }

    return {
      hit: false,
      stale: false,
      source: null,
      value: null,
      storedAtMs: null,
    };
  }

  /**
   * Write a value to memory, edge cache (`caches.default`), and optional KV.
   */
  async set<T>(key: string, value: T, options: CacheSetOptions): Promise<void> {
    const ttlSeconds = Math.max(1, Math.floor(options.ttlSeconds));
    const staleTtlSeconds = Math.max(
      ttlSeconds,
      Math.floor(options.staleTtlSeconds ?? Math.max(ttlSeconds * 5, 300))
    );
    const currentMs = this.now();
    const envelope: MarketCacheEnvelope<T> = {
      value,
      storedAtMs: currentMs,
      freshUntilMs: currentMs + ttlSeconds * 1000,
      staleUntilMs: currentMs + staleTtlSeconds * 1000,
    };

    const fk = this.fullKey(key);
    this.setMemory(fk, envelope);

    const serialized = JSON.stringify(envelope);

    if (this.edgeCache) {
      try {
        const response = new Response(serialized, {
          status: 200,
          headers: {
            'Content-Type': 'application/json; charset=utf-8',
            'Cache-Control': `public, max-age=${staleTtlSeconds}`,
          },
        });
        await this.edgeCache.put(this.edgeRequest(key), response);
      } catch {
        // Edge cache write errors must never break market lookups
      }
    }

    if (this.kv) {
      try {
        await this.kv.put(fk, serialized, {
          expirationTtl: Math.max(MIN_KV_TTL_SECONDS, staleTtlSeconds),
        });
      } catch {
        // KV write errors must never break market lookups
      }
    }
  }

  /**
   * Clear isolate-local memory entries (primarily for tests).
   */
  clearMemory(): void {
    this.memory.clear();
  }
}
