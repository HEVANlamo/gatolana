/**
 * Resilient Solana JSON-RPC Pool for Cloudflare Workers.
 *
 * Features:
 *   - Ordered, deduplicated RPC endpoint list resolved from
 *     SOLANA_DEVNET_RPC_URL + SOLANA_DEVNET_RPC_FALLBACK_URLS + public Devnet fallbacks.
 *   - Bounded retries on the active endpoint: max 2 retries with backoff + jitter
 *     (350ms, 900ms) on HTTP 429/502/503/504, timeout, or transient/rate-limit JSON-RPC errors.
 *   - Immediate failover to the next healthy RPC endpoint with endpoint cooldown and
 *     an overall wall-clock budget cap to protect Cloudflare Worker execution limits.
 *   - Strict host-only sanitization in diagnostics and error strings (never leaks API keys,
 *     credentials, or query tokens).
 *   - Resilient HTTP JSON-RPC wrappers (zero WebSocket dependency) for getGenesisHash,
 *     getLatestBlockhash, sendRawTransaction, confirmTransaction (via getSignatureStatuses),
 *     getAccountInfo, getMultipleAccountsInfo, getBalance, getMinimumBalanceForRentExemption,
 *     getBlockHeight, and graceful requestAirdrop.
 */

import { Buffer } from 'node:buffer';
import { PublicKey, type AccountInfo, type Commitment } from '@solana/web3.js';

export const DEFAULT_DEVNET_PRIMARY_RPC_URL = 'https://api.devnet.solana.com';

export const DEFAULT_DEVNET_FALLBACK_RPC_URLS: readonly string[] = [
  'https://devnet.rpcpool.com',
  'https://api.zan.top/solana-devnet',
];

export const DEFAULT_MAINNET_PRIMARY_RPC_URL = 'https://solana-rpc.publicnode.com';

export const DEFAULT_RETRY_DELAYS_MS: readonly number[] = [350, 900];
export const DEFAULT_JITTER_RATIO = 0.25;
export const DEFAULT_PER_ATTEMPT_TIMEOUT_MS = 7_000;
export const DEFAULT_WALL_CLOCK_BUDGET_MS = 18_000;
export const DEFAULT_ENDPOINT_COOLDOWN_MS = 30_000;
export const DEFAULT_CONFIRM_TIMEOUT_MS = 22_000;
export const DEFAULT_CONFIRM_INITIAL_DELAY_MS = 1_000;
export const DEFAULT_CONFIRM_POLL_INTERVAL_MS = 1_200;

export interface RpcPoolEnv {
  SOLANA_DEVNET_RPC_SECRET_URL?: string;
  SOLANA_MAINNET_RPC_SECRET_URL?: string;
  SOLANA_DEVNET_RPC_URL?: string;
  SOLANA_MAINNET_RPC_URL?: string;
  SOLANA_DEVNET_RPC_FALLBACK_URLS?: string;
}

export interface RpcEndpointDiagnostic {
  host: string;
  healthy: boolean;
  successCount: number;
  failureCount: number;
  rateLimitCount: number;
  lastError: string | null;
}

export interface RpcPoolDiagnostics {
  activeRpcHost: string;
  poolSize: number;
  failoverCount: number;
  retryCount: number;
  totalAttempts: number;
  endpoints: RpcEndpointDiagnostic[];
}

export interface ResilientSolanaRpcPoolOptions {
  urls: readonly string[];
  retryDelaysMs?: readonly number[];
  jitterRatio?: number;
  perAttemptTimeoutMs?: number;
  wallClockBudgetMs?: number;
  endpointCooldownMs?: number;
  confirmTimeoutMs?: number;
  confirmInitialDelayMs?: number;
  confirmPollIntervalMs?: number;
  fetchFn?: typeof fetch;
  sleep?: (ms: number) => Promise<void>;
  now?: () => number;
  random?: () => number;
}

export interface RpcCallOptions {
  wallClockBudgetMs?: number;
  perAttemptTimeoutMs?: number;
}

export interface SendRawTransactionOptions {
  skipPreflight?: boolean;
  preflightCommitment?: Commitment;
  maxRetries?: number;
}

export interface RpcSignatureStatus {
  slot: number;
  confirmations: number | null;
  err: unknown | null;
  confirmationStatus?: 'processed' | 'confirmed' | 'finalized' | null;
}

export interface ConfirmTransactionParams {
  signature: string;
  blockhash?: string;
  lastValidBlockHeight?: number;
  commitment?: Commitment;
  timeoutMs?: number;
}

export interface ConfirmTransactionResult {
  signature: string;
  confirmed: boolean;
  err: unknown | null;
  slot: number | null;
  confirmationStatus: 'processed' | 'confirmed' | 'finalized' | null;
  rpcHost: string;
}

export interface AirdropResult {
  ok: boolean;
  signature: string | null;
  error: string | null;
  rpcHost: string;
}

interface EndpointState {
  index: number;
  url: string;
  host: string;
  successCount: number;
  failureCount: number;
  rateLimitCount: number;
  unhealthyUntilMs: number;
  lastError: string | null;
}

interface RawAccountInfoResponse {
  data: [string, string];
  executable: boolean;
  lamports: number;
  owner: string;
  rentEpoch?: number;
}

interface JsonRpcErrorPayload {
  code?: number;
  message?: string;
  data?: unknown;
}

interface JsonRpcResponse<T> {
  jsonrpc?: string;
  id?: number | string;
  result?: T;
  error?: JsonRpcErrorPayload;
}

type FailureDisposition = 'retryable_same_endpoint' | 'failover_immediately' | 'fatal_domain';

export class SolanaRpcError extends Error {
  public readonly code: string | number;
  public readonly httpStatus?: number;
  public readonly rpcHost: string;
  public readonly retryable: boolean;
  public readonly isRateLimit: boolean;
  public readonly data?: unknown;

  constructor(params: {
    message: string;
    code: string | number;
    rpcHost: string;
    retryable: boolean;
    isRateLimit?: boolean;
    httpStatus?: number;
    data?: unknown;
  }) {
    super(sanitizeErrorText(params.message));
    this.name = 'SolanaRpcError';
    this.code = params.code;
    this.httpStatus = params.httpStatus;
    this.rpcHost = params.rpcHost;
    this.retryable = params.retryable;
    this.isRateLimit = params.isRateLimit ?? false;
    this.data = params.data;
  }
}

export class RpcPoolExhaustedError extends Error {
  public readonly method: string;
  public readonly attempts: number;
  public readonly failoverCount: number;
  public readonly budgetExceeded: boolean;
  public readonly lastError: string;
  public readonly diagnostics: RpcPoolDiagnostics;

  constructor(params: {
    method: string;
    attempts: number;
    failoverCount: number;
    budgetExceeded: boolean;
    lastError: string;
    diagnostics: RpcPoolDiagnostics;
  }) {
    const cleanLast = sanitizeErrorText(params.lastError);
    const endpointSummary = params.diagnostics.endpoints
      .map((e) => `${e.host}: ${sanitizeErrorText(e.lastError ?? 'no error')}`)
      .join(' | ');
    const detail = endpointSummary || cleanLast;
    super(
      params.budgetExceeded
        ? `Solana RPC wall-clock budget exceeded during ${params.method} after ${params.attempts} attempt(s) (active=${params.diagnostics.activeRpcHost}): ${detail}`
        : `All ${params.diagnostics.poolSize} Solana RPC endpoint(s) failed during ${params.method} after ${params.attempts} attempt(s): ${detail}`
    );
    this.name = 'RpcPoolExhaustedError';
    this.method = params.method;
    this.attempts = params.attempts;
    this.failoverCount = params.failoverCount;
    this.budgetExceeded = params.budgetExceeded;
    this.lastError = cleanLast;
    this.diagnostics = params.diagnostics;
  }
}

const BASE58_ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';

function encodeBase58Bytes(bytes: Uint8Array): string {
  if (bytes.length === 0) return '';
  let leadingZeros = 0;
  while (leadingZeros < bytes.length && bytes[leadingZeros] === 0) {
    leadingZeros += 1;
  }
  const digits: number[] = [0];
  for (let i = leadingZeros; i < bytes.length; i++) {
    let carry = bytes[i];
    for (let j = 0; j < digits.length; j++) {
      carry += digits[j] << 8;
      digits[j] = carry % 58;
      carry = Math.floor(carry / 58);
    }
    while (carry > 0) {
      digits.push(carry % 58);
      carry = Math.floor(carry / 58);
    }
  }
  let out = '1'.repeat(leadingZeros);
  for (let i = digits.length - 1; i >= 0; i--) {
    out += BASE58_ALPHABET[digits[i]];
  }
  return out;
}

function extractFirstSignatureBase58(rawTx: Uint8Array): string | null {
  if (rawTx.length < 65) return null;
  let offset = 0;
  let sigCount = 0;
  let shift = 0;
  for (let i = 0; i < 3 && offset < rawTx.length; i++) {
    const byte = rawTx[offset++];
    sigCount |= (byte & 0x7f) << shift;
    if ((byte & 0x80) === 0) break;
    shift += 7;
  }
  if (sigCount < 1 || rawTx.length < offset + 64) {
    return null;
  }
  const sigBytes = rawTx.subarray(offset, offset + 64);
  if (sigBytes.every((b) => b === 0)) {
    return null;
  }
  return encodeBase58Bytes(sigBytes);
}

/**
 * Returns strictly the sanitized host (hostname + optional port) of an RPC URL.
 * Never includes credentials, secret path tokens, query parameters, or fragments.
 */
export function sanitizeRpcHost(rawUrl: string): string {
  try {
    const parsed = new URL(rawUrl.trim());
    return parsed.host || 'invalid-rpc-host';
  } catch {
    return 'invalid-rpc-host';
  }
}

/**
 * Scrubs any embedded URLs (which may contain API keys in query/path/userinfo)
 * and key=value token fragments from error messages before logging or returning diagnostics.
 */
export function sanitizeErrorText(text: string): string {
  const withoutUrls = text.replace(/https?:\/\/[^\s'"<>)]+/gi, (match) =>
    sanitizeRpcHost(match)
  );
  return withoutUrls.replace(
    /([?&]?(?:api[-_]?key|token|secret|auth|key)=)[^\s&'",;)]+/gi,
    '$1[REDACTED]'
  );
}

function normalizeUrlForDedupe(rawUrl: string): { valid: boolean; normalized: string; key: string } {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    return { valid: false, normalized: '', key: '' };
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
      return { valid: false, normalized: '', key: '' };
    }
    const cleanPathname = parsed.pathname === '/' ? '' : parsed.pathname.replace(/\/+$/, '');
    const key = `${parsed.protocol.toLowerCase()}//${parsed.host.toLowerCase()}${cleanPathname}${parsed.search}`;
    return { valid: true, normalized: trimmed, key };
  } catch {
    return { valid: false, normalized: '', key: '' };
  }
}

export function parseRpcUrlList(raw?: string | readonly string[] | null): string[] {
  if (!raw) return [];
  const pieces = Array.isArray(raw)
    ? raw.flatMap((entry) => String(entry).split(/[\s,;]+/))
    : String(raw).split(/[\s,;]+/);
  return pieces.map((s) => s.trim()).filter(Boolean);
}

export function dedupeOrderedRpcUrls(urls: readonly string[]): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of urls) {
    const { valid, normalized, key } = normalizeUrlForDedupe(raw);
    if (!valid || seen.has(key)) continue;
    seen.add(key);
    result.push(normalized);
  }
  return result;
}

/**
 * Builds an ordered, unique list of Solana Devnet RPC endpoints from:
 *   1. SOLANA_DEVNET_RPC_URL (env var or Wrangler secret)
 *   2. SOLANA_DEVNET_RPC_FALLBACK_URLS (comma/whitespace-separated)
 *   3. Built-in public Devnet fallbacks
 */
export function resolveDevnetRpcUrls(env?: RpcPoolEnv): string[] {
  const candidates: string[] = [
    ...parseRpcUrlList(env?.SOLANA_DEVNET_RPC_SECRET_URL),
    ...parseRpcUrlList(env?.SOLANA_DEVNET_RPC_URL),
    ...parseRpcUrlList(env?.SOLANA_DEVNET_RPC_FALLBACK_URLS),
    DEFAULT_DEVNET_PRIMARY_RPC_URL,
    ...DEFAULT_DEVNET_FALLBACK_RPC_URLS,
  ];
  return dedupeOrderedRpcUrls(candidates);
}

export function resolveMainnetRpcUrl(env?: RpcPoolEnv): string {
  const urls = dedupeOrderedRpcUrls([
    ...parseRpcUrlList(env?.SOLANA_MAINNET_RPC_SECRET_URL),
    ...parseRpcUrlList(env?.SOLANA_MAINNET_RPC_URL),
    DEFAULT_MAINNET_PRIMARY_RPC_URL,
  ]);
  return urls[0] ?? DEFAULT_MAINNET_PRIMARY_RPC_URL;
}

const RETRYABLE_HTTP_STATUSES = new Set([408, 429, 502, 503, 504, 520, 521, 522, 523, 524]);

const RATE_LIMIT_OR_TRANSIENT_JSONRPC_CODES = new Set([
  429,
  -32429,
  -32005, // Node is unhealthy / behind
  -32004, // Block not available
  -32009, // Slot was skipped / missing
  -32603, // Internal RPC node error
]);

const FAILOVER_JSONRPC_CODES = new Set([
  401,
  403,
  -16401, // Paid plan / feature restriction
  -32601, // Method not found / disabled on provider
  -32052, // Provider access/capability error
]);

const RATE_LIMIT_MESSAGE_RE =
  /too many requests|rate[\s_-]*limit|429|throttle|quota exceeded/i;

const TRANSIENT_MESSAGE_RE =
  /timeout|timed out|node is behind|unhealthy|try again|overloaded|temporarily unavailable|gateway|service unavailable|connection reset|socket hang up|fetch failed/i;

const AUTH_OR_ENDPOINT_REJECT_RE =
  /api[\s_-]*key|unauthorized|forbidden|not allowed|access denied|method not found|disabled on this endpoint|origin not allowed|paid plans? only|upgrade your subscription/i;

function classifyHttpStatus(status: number): {
  disposition: FailureDisposition;
  isRateLimit: boolean;
} {
  if (status === 429) {
    return { disposition: 'failover_immediately', isRateLimit: true };
  }
  if (RETRYABLE_HTTP_STATUSES.has(status)) {
    return { disposition: 'retryable_same_endpoint', isRateLimit: false };
  }
  return { disposition: 'failover_immediately', isRateLimit: false };
}

function classifyJsonRpcError(error: JsonRpcErrorPayload): {
  disposition: FailureDisposition;
  isRateLimit: boolean;
} {
  const code = typeof error.code === 'number' ? error.code : undefined;
  const message = typeof error.message === 'string' ? error.message : '';

  if (code === 429 || code === -32429 || RATE_LIMIT_MESSAGE_RE.test(message)) {
    return { disposition: 'retryable_same_endpoint', isRateLimit: true };
  }
  if (
    (code !== undefined && RATE_LIMIT_OR_TRANSIENT_JSONRPC_CODES.has(code)) ||
    TRANSIENT_MESSAGE_RE.test(message)
  ) {
    return { disposition: 'retryable_same_endpoint', isRateLimit: false };
  }
  if (
    (code !== undefined && FAILOVER_JSONRPC_CODES.has(code)) ||
    AUTH_OR_ENDPOINT_REJECT_RE.test(message)
  ) {
    return { disposition: 'failover_immediately', isRateLimit: false };
  }
  return { disposition: 'fatal_domain', isRateLimit: false };
}

function defaultSleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function toPubkeyString(pubkey: PublicKey | string): string {
  return typeof pubkey === 'string' ? pubkey.trim() : pubkey.toBase58();
}

function decodeRawAccountInfo(
  raw: RawAccountInfoResponse | null
): AccountInfo<Buffer> | null {
  if (!raw) return null;
  const base64Data = Array.isArray(raw.data) ? raw.data[0] : '';
  return {
    executable: Boolean(raw.executable),
    owner: new PublicKey(raw.owner),
    lamports: Number(raw.lamports),
    data: Buffer.from(base64Data, 'base64'),
    rentEpoch: raw.rentEpoch,
  };
}

function meetsCommitment(
  observed: 'processed' | 'confirmed' | 'finalized' | null | undefined,
  desired: Commitment
): boolean {
  if (!observed) return false;
  if (desired === 'finalized') {
    return observed === 'finalized';
  }
  if (desired === 'confirmed' || desired === 'single' || desired === 'singleGossip') {
    return observed === 'confirmed' || observed === 'finalized';
  }
  return observed === 'processed' || observed === 'confirmed' || observed === 'finalized';
}

export class ResilientSolanaRpcPool {
  private readonly endpoints: EndpointState[];
  private readonly retryDelaysMs: readonly number[];
  private readonly jitterRatio: number;
  private readonly perAttemptTimeoutMs: number;
  private readonly wallClockBudgetMs: number;
  private readonly endpointCooldownMs: number;
  private readonly confirmTimeoutMs: number;
  private readonly confirmInitialDelayMs: number;
  private readonly confirmPollIntervalMs: number;
  private readonly fetchFn: typeof fetch;
  private readonly sleepFn: (ms: number) => Promise<void>;
  private readonly nowFn: () => number;
  private readonly randomFn: () => number;

  private activeIndex = 0;
  private requestIdSeq = 0;
  private failoverCount = 0;
  private retryCount = 0;
  private totalAttempts = 0;

  constructor(options: ResilientSolanaRpcPoolOptions) {
    const deduped = dedupeOrderedRpcUrls(options.urls);
    const effectiveUrls =
      deduped.length > 0 ? deduped : dedupeOrderedRpcUrls([DEFAULT_DEVNET_PRIMARY_RPC_URL]);

    this.endpoints = effectiveUrls.map((url, index) => ({
      index,
      url,
      host: sanitizeRpcHost(url),
      successCount: 0,
      failureCount: 0,
      rateLimitCount: 0,
      unhealthyUntilMs: 0,
      lastError: null,
    }));

    this.retryDelaysMs = options.retryDelaysMs ?? DEFAULT_RETRY_DELAYS_MS;
    this.jitterRatio = options.jitterRatio ?? DEFAULT_JITTER_RATIO;
    this.perAttemptTimeoutMs = options.perAttemptTimeoutMs ?? DEFAULT_PER_ATTEMPT_TIMEOUT_MS;
    this.wallClockBudgetMs = options.wallClockBudgetMs ?? DEFAULT_WALL_CLOCK_BUDGET_MS;
    this.endpointCooldownMs = options.endpointCooldownMs ?? DEFAULT_ENDPOINT_COOLDOWN_MS;
    this.confirmTimeoutMs = options.confirmTimeoutMs ?? DEFAULT_CONFIRM_TIMEOUT_MS;
    this.confirmInitialDelayMs =
      options.confirmInitialDelayMs ?? DEFAULT_CONFIRM_INITIAL_DELAY_MS;
    this.confirmPollIntervalMs =
      options.confirmPollIntervalMs ?? DEFAULT_CONFIRM_POLL_INTERVAL_MS;
    this.fetchFn = options.fetchFn ?? ((input, init) => globalThis.fetch(input, init));
    this.sleepFn = options.sleep ?? defaultSleep;
    this.nowFn = options.now ?? (() => Date.now());
    this.randomFn = options.random ?? (() => Math.random());
  }

  static fromDevnetEnv(
    env?: RpcPoolEnv,
    overrides: Omit<ResilientSolanaRpcPoolOptions, 'urls'> = {}
  ): ResilientSolanaRpcPool {
    return new ResilientSolanaRpcPool({
      urls: resolveDevnetRpcUrls(env),
      ...overrides,
    });
  }

  getActiveRpcHost(): string {
    return this.endpoints[this.activeIndex]?.host ?? sanitizeRpcHost(DEFAULT_DEVNET_PRIMARY_RPC_URL);
  }

  getEndpointHosts(): string[] {
    return this.endpoints.map((ep) => ep.host);
  }

  getDiagnostics(): RpcPoolDiagnostics {
    const currentMs = this.nowFn();
    return {
      activeRpcHost: this.getActiveRpcHost(),
      poolSize: this.endpoints.length,
      failoverCount: this.failoverCount,
      retryCount: this.retryCount,
      totalAttempts: this.totalAttempts,
      endpoints: this.endpoints.map((ep) => ({
        host: ep.host,
        healthy: ep.unhealthyUntilMs <= currentMs,
        successCount: ep.successCount,
        failureCount: ep.failureCount,
        rateLimitCount: ep.rateLimitCount,
        lastError: ep.lastError,
      })),
    };
  }

  private buildCandidateOrder(currentMs: number): EndpointState[] {
    const rotated: EndpointState[] = [];
    for (let offset = 0; offset < this.endpoints.length; offset++) {
      rotated.push(this.endpoints[(this.activeIndex + offset) % this.endpoints.length]);
    }
    const healthy = rotated.filter((ep) => ep.unhealthyUntilMs <= currentMs);
    const cooling = rotated.filter((ep) => ep.unhealthyUntilMs > currentMs);
    return [...healthy, ...cooling];
  }

  private computeRetryDelayMs(retryIndex: number): number {
    const base =
      this.retryDelaysMs[Math.min(retryIndex, this.retryDelaysMs.length - 1)] ?? 350;
    const clampedRandom = Math.min(1, Math.max(0, this.randomFn()));
    const jitter = Math.floor(base * this.jitterRatio * clampedRandom);
    return base + jitter;
  }

  private async executeSingleHttpAttempt<T>(
    endpoint: EndpointState,
    method: string,
    params: unknown[],
    timeoutMs: number
  ): Promise<
    | { ok: true; result: T }
    | {
        ok: false;
        disposition: FailureDisposition;
        isRateLimit: boolean;
        message: string;
        code: string | number;
        httpStatus?: number;
        data?: unknown;
      }
  > {
    const requestId = ++this.requestIdSeq;
    const body = JSON.stringify({
      jsonrpc: '2.0',
      id: requestId,
      method,
      params,
    });

    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, Math.max(1, timeoutMs));

    let response: Response;
    try {
      response = await this.fetchFn(endpoint.url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body,
        signal: controller.signal,
      });
    } catch (err) {
      const rawMessage = timedOut
        ? `RPC request timed out after ${timeoutMs}ms`
        : err instanceof Error
          ? err.message
          : String(err);
      return {
        ok: false,
        disposition: 'retryable_same_endpoint',
        isRateLimit: false,
        message: sanitizeErrorText(rawMessage),
        code: timedOut ? 'TIMEOUT' : 'NETWORK_ERROR',
      };
    } finally {
      clearTimeout(timer);
    }

    if (!response.ok) {
      let bodySnippet = '';
      try {
        const text = await response.text();
        bodySnippet = text.slice(0, 180).trim();
      } catch {
        bodySnippet = '';
      }
      const { disposition, isRateLimit } = classifyHttpStatus(response.status);
      return {
        ok: false,
        disposition,
        isRateLimit,
        httpStatus: response.status,
        code: `HTTP_${response.status}`,
        message: sanitizeErrorText(
          `HTTP ${response.status} from ${endpoint.host}${bodySnippet ? `: ${bodySnippet}` : ''}`
        ),
      };
    }

    let parsed: JsonRpcResponse<T>;
    try {
      parsed = (await response.json()) as JsonRpcResponse<T>;
    } catch {
      return {
        ok: false,
        disposition: 'failover_immediately',
        isRateLimit: false,
        httpStatus: response.status,
        code: 'INVALID_JSON',
        message: `Invalid JSON-RPC response from ${endpoint.host}`,
      };
    }

    if (parsed.error) {
      const { disposition, isRateLimit } = classifyJsonRpcError(parsed.error);
      const errCode = parsed.error.code ?? 'JSON_RPC_ERROR';
      const errMsg = sanitizeErrorText(
        parsed.error.message || `JSON-RPC error ${String(errCode)} from ${endpoint.host}`
      );
      return {
        ok: false,
        disposition,
        isRateLimit,
        code: errCode,
        message: errMsg,
        data: parsed.error.data,
      };
    }

    if (!('result' in parsed)) {
      return {
        ok: false,
        disposition: 'failover_immediately',
        isRateLimit: false,
        code: 'MISSING_RESULT',
        message: `JSON-RPC response from ${endpoint.host} omitted result field`,
      };
    }

    return { ok: true, result: parsed.result as T };
  }

  async rpcRequest<T>(
    method: string,
    params: unknown[] = [],
    options: RpcCallOptions = {}
  ): Promise<T> {
    const startMs = this.nowFn();
    const budgetMs = options.wallClockBudgetMs ?? this.wallClockBudgetMs;
    const deadlineMs = startMs + budgetMs;
    const attemptCapMs = options.perAttemptTimeoutMs ?? this.perAttemptTimeoutMs;
    const maxRetries = this.retryDelaysMs.length;

    const candidates = this.buildCandidateOrder(startMs);
    let callAttempts = 0;
    let callFailovers = 0;
    let budgetExceeded = false;
    let lastErrorMessage = 'No RPC endpoints attempted';

    for (let candidateIdx = 0; candidateIdx < candidates.length; candidateIdx++) {
      const endpoint = candidates[candidateIdx];
      const hasNextCandidate = candidateIdx < candidates.length - 1;

      for (let retryIdx = 0; retryIdx <= maxRetries; retryIdx++) {
        const remainingMs = deadlineMs - this.nowFn();
        if (remainingMs <= 0) {
          budgetExceeded = true;
          break;
        }

        const timeoutMs = Math.min(attemptCapMs, Math.max(100, remainingMs));
        callAttempts += 1;
        this.totalAttempts += 1;

        const attempt = await this.executeSingleHttpAttempt<T>(
          endpoint,
          method,
          params,
          timeoutMs
        );

        if (attempt.ok) {
          endpoint.successCount += 1;
          endpoint.unhealthyUntilMs = 0;
          endpoint.lastError = null;
          if (endpoint.index !== this.activeIndex) {
            this.activeIndex = endpoint.index;
          }
          return attempt.result;
        }

        endpoint.failureCount += 1;
        if (attempt.isRateLimit) {
          endpoint.rateLimitCount += 1;
        }
        endpoint.lastError = attempt.message;
        lastErrorMessage = `[${endpoint.host}] ${attempt.message}`;

        if (attempt.disposition === 'fatal_domain') {
          throw new SolanaRpcError({
            message: attempt.message,
            code: attempt.code,
            rpcHost: endpoint.host,
            retryable: false,
            isRateLimit: false,
            httpStatus: attempt.httpStatus,
            data: attempt.data,
          });
        }

        if (attempt.disposition === 'retryable_same_endpoint' && retryIdx < maxRetries) {
          const delayMs = this.computeRetryDelayMs(retryIdx);
          if (this.nowFn() + delayMs >= deadlineMs) {
            if (hasNextCandidate && deadlineMs - this.nowFn() > 100) {
              // Not enough wall-clock budget left to wait and retry this endpoint;
              // immediately fail over to the next candidate while budget remains.
              endpoint.unhealthyUntilMs = this.nowFn() + this.endpointCooldownMs;
              break;
            }
            budgetExceeded = true;
            break;
          }
          this.retryCount += 1;
          await this.sleepFn(delayMs);
          continue;
        }

        // Endpoint exhausted its bounded retries (or failed with immediate-failover error)
        endpoint.unhealthyUntilMs = this.nowFn() + this.endpointCooldownMs;
        break;
      }

      if (budgetExceeded || this.nowFn() >= deadlineMs) {
        budgetExceeded = true;
        break;
      }

      if (hasNextCandidate) {
        this.failoverCount += 1;
        callFailovers += 1;
      }
    }

    throw new RpcPoolExhaustedError({
      method,
      attempts: callAttempts,
      failoverCount: callFailovers,
      budgetExceeded,
      lastError: lastErrorMessage,
      diagnostics: this.getDiagnostics(),
    });
  }

  async getGenesisHash(options?: RpcCallOptions): Promise<string> {
    const hash = await this.rpcRequest<string>('getGenesisHash', [], options);
    return String(hash).trim();
  }

  async getLatestBlockhash(
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<{ blockhash: string; lastValidBlockHeight: number }> {
    const response = await this.rpcRequest<{
      value: { blockhash: string; lastValidBlockHeight: number };
    }>('getLatestBlockhash', [{ commitment }], options);
    return {
      blockhash: response.value.blockhash,
      lastValidBlockHeight: Number(response.value.lastValidBlockHeight),
    };
  }

  async sendRawTransaction(
    rawTransaction: Uint8Array | Buffer,
    options: SendRawTransactionOptions = {}
  ): Promise<string> {
    const rawBytes =
      rawTransaction instanceof Uint8Array ? rawTransaction : Uint8Array.from(rawTransaction);
    const expectedSig = extractFirstSignatureBase58(rawBytes);
    const encoded = Buffer.from(rawBytes).toString('base64');

    try {
      return await this.rpcRequest<string>('sendTransaction', [
        encoded,
        {
          encoding: 'base64',
          skipPreflight: options.skipPreflight ?? false,
          preflightCommitment: options.preflightCommitment ?? 'confirmed',
          maxRetries: options.maxRetries ?? 2,
        },
      ]);
    } catch (err) {
      if (
        expectedSig &&
        err instanceof SolanaRpcError &&
        /already been processed/i.test(err.message)
      ) {
        return expectedSig;
      }
      throw err;
    }
  }

  async getSignatureStatuses(
    signatures: string[],
    options: { searchTransactionHistory?: boolean } = {},
    rpcOptions?: RpcCallOptions
  ): Promise<Array<RpcSignatureStatus | null>> {
    const response = await this.rpcRequest<{
      value: Array<RpcSignatureStatus | null>;
    }>(
      'getSignatureStatuses',
      [
        signatures,
        {
          searchTransactionHistory: options.searchTransactionHistory ?? true,
        },
      ],
      rpcOptions
    );
    return response.value ?? signatures.map(() => null);
  }

  async getBlockHeight(
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<number> {
    const height = await this.rpcRequest<number>('getBlockHeight', [{ commitment }], options);
    return Number(height);
  }

  async confirmTransaction(params: ConfirmTransactionParams): Promise<ConfirmTransactionResult> {
    const commitment = params.commitment ?? 'confirmed';
    const timeoutMs = params.timeoutMs ?? this.confirmTimeoutMs;
    const deadlineMs = this.nowFn() + timeoutMs;

    if (this.confirmInitialDelayMs > 0) {
      const initialWait = Math.min(this.confirmInitialDelayMs, Math.max(0, deadlineMs - this.nowFn()));
      if (initialWait > 0) {
        await this.sleepFn(initialWait);
      }
    }

    let pollCount = 0;
    const maxPolls = Math.max(
      10,
      Math.ceil(timeoutMs / Math.max(50, this.confirmPollIntervalMs)) + 5
    );
    while (this.nowFn() < deadlineMs && pollCount < maxPolls) {
      const remainingBeforePoll = Math.max(250, deadlineMs - this.nowFn());
      const statuses = await this.getSignatureStatuses(
        [params.signature],
        { searchTransactionHistory: pollCount > 0 },
        { wallClockBudgetMs: Math.min(this.wallClockBudgetMs, remainingBeforePoll) }
      );
      const status = statuses[0];

      if (status) {
        if (status.err) {
          return {
            signature: params.signature,
            confirmed: false,
            err: status.err,
            slot: status.slot ?? null,
            confirmationStatus: status.confirmationStatus ?? null,
            rpcHost: this.getActiveRpcHost(),
          };
        }
        if (meetsCommitment(status.confirmationStatus, commitment)) {
          return {
            signature: params.signature,
            confirmed: true,
            err: null,
            slot: status.slot ?? null,
            confirmationStatus: status.confirmationStatus ?? null,
            rpcHost: this.getActiveRpcHost(),
          };
        }
      }

      pollCount += 1;

      if (params.lastValidBlockHeight !== undefined && pollCount % 3 === 0) {
        const remainingForHeight = deadlineMs - this.nowFn();
        if (remainingForHeight > 300) {
          try {
            const currentHeight = await this.getBlockHeight(commitment, {
              wallClockBudgetMs: Math.min(this.wallClockBudgetMs, remainingForHeight),
            });
            if (currentHeight > params.lastValidBlockHeight) {
              // One final check with searchTransactionHistory before declaring expiry
              const finalStatuses = await this.getSignatureStatuses(
                [params.signature],
                { searchTransactionHistory: true },
                { wallClockBudgetMs: Math.max(500, deadlineMs - this.nowFn()) }
              );
              const finalStatus = finalStatuses[0];
              if (finalStatus && !finalStatus.err && meetsCommitment(finalStatus.confirmationStatus, commitment)) {
                return {
                  signature: params.signature,
                  confirmed: true,
                  err: null,
                  slot: finalStatus.slot ?? null,
                  confirmationStatus: finalStatus.confirmationStatus ?? null,
                  rpcHost: this.getActiveRpcHost(),
                };
              }
              throw new Error(
                `Transaction ${params.signature} expired: block height ${currentHeight} exceeded lastValidBlockHeight ${params.lastValidBlockHeight}`
              );
            }
          } catch (heightErr) {
            if (heightErr instanceof Error && heightErr.message.includes('expired')) {
              throw heightErr;
            }
            // Ignore transient block height lookup failure and keep polling signature status
          }
        }
      }

      const remainingAfterPoll = deadlineMs - this.nowFn();
      if (remainingAfterPoll <= 0) {
        break;
      }
      const waitMs = Math.min(this.confirmPollIntervalMs, remainingAfterPoll);
      if (waitMs > 0) {
        await this.sleepFn(waitMs);
      }
    }

    throw new Error(
      `Transaction ${params.signature} confirmation timed out after ${timeoutMs}ms (activeRpc=${this.getActiveRpcHost()})`
    );
  }

  async getAccountInfo(
    pubkey: PublicKey | string,
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<AccountInfo<Buffer> | null> {
    const response = await this.rpcRequest<{
      value: RawAccountInfoResponse | null;
    }>(
      'getAccountInfo',
      [toPubkeyString(pubkey), { encoding: 'base64', commitment }],
      options
    );
    return decodeRawAccountInfo(response.value);
  }

  async getMultipleAccountsInfo(
    pubkeys: ReadonlyArray<PublicKey | string>,
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<Array<AccountInfo<Buffer> | null>> {
    if (pubkeys.length === 0) return [];
    const response = await this.rpcRequest<{
      value: Array<RawAccountInfoResponse | null>;
    }>(
      'getMultipleAccounts',
      [pubkeys.map(toPubkeyString), { encoding: 'base64', commitment }],
      options
    );
    return (response.value ?? []).map(decodeRawAccountInfo);
  }

  async getBalance(
    pubkey: PublicKey | string,
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<number> {
    const response = await this.rpcRequest<{ value: number }>(
      'getBalance',
      [toPubkeyString(pubkey), { commitment }],
      options
    );
    return Number(response.value);
  }

  async getMinimumBalanceForRentExemption(
    dataLength: number,
    commitment: Commitment = 'confirmed',
    options?: RpcCallOptions
  ): Promise<number> {
    const lamports = await this.rpcRequest<number>(
      'getMinimumBalanceForRentExemption',
      [dataLength, { commitment }],
      options
    );
    return Number(lamports);
  }

  /**
   * Graceful Devnet airdrop wrapper: attempts across the RPC pool and returns a structured
   * result instead of throwing when Devnet public faucets are rate-limited or disabled.
   */
  async requestAirdrop(
    pubkey: PublicKey | string,
    lamports: number,
    options: { commitment?: Commitment; confirm?: boolean; wallClockBudgetMs?: number } = {}
  ): Promise<AirdropResult> {
    const commitment = options.commitment ?? 'confirmed';
    try {
      const signature = await this.rpcRequest<string>(
        'requestAirdrop',
        [toPubkeyString(pubkey), lamports, { commitment }],
        { wallClockBudgetMs: options.wallClockBudgetMs ?? Math.min(10_000, this.wallClockBudgetMs) }
      );
      if (options.confirm) {
        const confirmation = await this.confirmTransaction({
          signature,
          commitment,
          timeoutMs: Math.min(12_000, this.confirmTimeoutMs),
        });
        if (!confirmation.confirmed || confirmation.err) {
          return {
            ok: false,
            signature,
            error: `Airdrop transaction failed: ${JSON.stringify(confirmation.err)}`,
            rpcHost: this.getActiveRpcHost(),
          };
        }
      }
      return {
        ok: true,
        signature,
        error: null,
        rpcHost: this.getActiveRpcHost(),
      };
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      return {
        ok: false,
        signature: null,
        error: sanitizeErrorText(message),
        rpcHost: this.getActiveRpcHost(),
      };
    }
  }
}
