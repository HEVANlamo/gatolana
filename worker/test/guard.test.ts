import { Buffer } from 'node:buffer';
import { describe, expect, it } from 'vitest';
import { Hono } from 'hono';
import { PublicKey, type AccountInfo } from '@solana/web3.js';
import { TOKEN_PROGRAM_ID } from '@solana/spl-token';
import app from '../src/index';
import { createGuardRoutes } from '../src/routes/guard';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type ApiErrorResponse,
  type WorkerEnv,
} from '../src/types';
import type { CacheableEnv } from '../src/services/cache';
import type {
  EnrichedMarketQualityInfo,
  MarketDataProvider,
} from '../src/services/marketDataProvider';
import type { SolanaRpcAdapter } from '../src/routes/review';
import type { DomainGuardResult } from '../src/services/domainGuard';
import type {
  AddressGuardResult,
  TokenIdentityGuardResult,
} from '../src/services/addressGuard';

const FIXED_NOW = () => new Date('2026-12-15T12:00:00.000Z');
const USDC_MINT = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v';
const FAKE_USDC_MINT = '7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU';
const UNVERIFIED_MINT = '9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin';
const RANDOM_WALLET = 'GQf6ZiSMgEdrzeHjwTeVDn3LaEPww7sxv2KBnXci3RrX';
const JUPITER_V6_PROGRAM = 'JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4';

function makeEnrichedMarket(
  overrides: Partial<EnrichedMarketQualityInfo> & { mint: string }
): EnrichedMarketQualityInfo {
  const { mint, ...rest } = overrides;
  return {
    mint,
    symbol: null,
    name: null,
    referencePriceUsd: null,
    priceStatusMessage: PRICE_UNAVAILABLE_MESSAGE,
    priceChange24hPct: null,
    largestPoolLiquidityUsd: null,
    poolAgeDays: null,
    poolCreatedAtIso: null,
    volume24hUsd: null,
    top10HolderSharePct: null,
    recentTradeCount24h: null,
    dataTier: 'keyless',
    sourceCluster: 'mainnet-beta',
    fetchedAtIso: FIXED_NOW().toISOString(),
    attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
    priceUnavailableReason: PRICE_UNAVAILABLE_MESSAGE,
    poolAgeHours: null,
    largestPoolAddress: null,
    recentTrades: [],
    ohlcv24h: [],
    holdersChart: [],
    degraded: false,
    warnings: [],
    ...rest,
  };
}

function createFakeMarketProvider(
  map: Record<string, EnrichedMarketQualityInfo>
): MarketDataProvider {
  return {
    tier: 'keyless',
    async getTokenMarketQuality(mint: string) {
      return map[mint] ?? makeEnrichedMarket({ mint });
    },
  } as unknown as MarketDataProvider;
}

function createFakeRpc(
  accounts: Record<string, AccountInfo<Buffer> | null>
): SolanaRpcAdapter {
  return {
    async getAccountInfo(pubkey: PublicKey) {
      return accounts[pubkey.toBase58()] ?? null;
    },
    async getMultipleAccountsInfo(pubkeys: PublicKey[]) {
      return pubkeys.map((k) => accounts[k.toBase58()] ?? null);
    },
    async getAddressLookupTable() {
      return null;
    },
    async getLatestBlockhash() {
      return { blockhash: '11111111111111111111111111111111', lastValidBlockHeight: 100 };
    },
    async getTokenAccountsByOwner() {
      return [];
    },
  };
}

function buildMinimalSplMintAccount(decimals = 6): AccountInfo<Buffer> {
  // Standard 82-byte SPL Token Mint layout (mintAuthority=None, supply=1_000_000, decimals, isInitialized=1, freezeAuthority=None)
  const buf = Buffer.alloc(82, 0);
  buf.writeBigUInt64LE(1_000_000n, 36);
  buf[44] = decimals;
  buf[45] = 1; // isInitialized
  return {
    executable: false,
    lamports: 1_461_600,
    owner: TOKEN_PROGRAM_ID,
    data: buf,
    rentEpoch: 0,
  };
}

function createTestGuardApp(params: {
  marketMap?: Record<string, EnrichedMarketQualityInfo>;
  accounts?: Record<string, AccountInfo<Buffer> | null>;
} = {}) {
  const testApp = new Hono<{ Bindings: WorkerEnv & CacheableEnv }>();
  const provider = createFakeMarketProvider(params.marketMap ?? {});
  const rpc = createFakeRpc(params.accounts ?? {});
  testApp.route(
    '/v1/guard',
    createGuardRoutes({
      createProvider: () => provider,
      createRpc: () => rpc,
      now: FIXED_NOW,
    })
  );
  return testApp;
}

describe('Worker /v1/guard/domain — Hostname-Only Privacy Enforcement', () => {
  it('rejects GET with full https:// URL using HTTP 400 PRIVACY_HOST_ONLY and never echoes the URL', async () => {
    const secretToken = 'session_secret_987654';
    const fullUrl = `https://jup.ag/swap?auth=${secretToken}`;
    const res = await app.request(
      `/v1/guard/domain?host=${encodeURIComponent(fullUrl)}`
    );
    expect(res.status).toBe(400);
    const rawText = await res.text();
    expect(rawText).not.toContain(secretToken);
    expect(rawText).not.toContain('/swap');
    const json = JSON.parse(rawText) as ApiErrorResponse;
    expect(json.ok).toBe(false);
    expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('rejects GET with path `/` using HTTP 400 PRIVACY_HOST_ONLY', async () => {
    const res = await app.request('/v1/guard/domain?host=jup.ag/swap/SOL-USDC');
    expect(res.status).toBe(400);
    const json = (await res.json()) as ApiErrorResponse;
    expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('rejects GET with query `?` using HTTP 400 PRIVACY_HOST_ONLY', async () => {
    const res = await app.request(
      `/v1/guard/domain?host=${encodeURIComponent('jup.ag?ref=private123')}`
    );
    expect(res.status).toBe(400);
    const rawText = await res.text();
    expect(rawText).not.toContain('private123');
    const json = JSON.parse(rawText) as ApiErrorResponse;
    expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('rejects GET with unencoded `?` query inside host param using HTTP 400 PRIVACY_HOST_ONLY', async () => {
    const res = await app.request('/v1/guard/domain?host=jup.ag?token=abc');
    expect(res.status).toBe(400);
    const json = (await res.json()) as ApiErrorResponse;
    expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('rejects GET with `url=` parameter using HTTP 400 PRIVACY_HOST_ONLY', async () => {
    const res = await app.request(
      `/v1/guard/domain?url=${encodeURIComponent('https://jup.ag')}`
    );
    expect(res.status).toBe(400);
    const json = (await res.json()) as ApiErrorResponse;
    expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('rejects POST with full URL, path, query, or `url` field using HTTP 400 PRIVACY_HOST_ONLY', async () => {
    const cases = [
      { host: 'https://jup.ag' },
      { host: 'http://jup.ag/swap' },
      { host: 'jup.ag/swap' },
      { host: 'jup.ag?wallet=secret' },
      { host: 'jup.ag#section' },
      { host: 'jup.ag%2Fswap' },
      { url: 'https://jup.ag/swap' },
    ];

    for (const payload of cases) {
      const res = await app.request('/v1/guard/domain', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      expect(res.status).toBe(400);
      const rawText = await res.text();
      expect(rawText).not.toContain('secret');
      const json = JSON.parse(rawText) as ApiErrorResponse;
      expect(json.ok).toBe(false);
      expect(json.error.code).toBe('PRIVACY_HOST_ONLY');
    }
  });

  it('rejects missing or invalid bare hostnames with HTTP 400 INVALID_REQUEST', async () => {
    const missing = await app.request('/v1/guard/domain');
    expect(missing.status).toBe(400);
    const missingJson = (await missing.json()) as ApiErrorResponse;
    expect(missingJson.error.code).toBe('INVALID_REQUEST');

    const singleLabel = await app.request('/v1/guard/domain?host=localhost');
    expect(singleLabel.status).toBe(400);
    const singleJson = (await singleLabel.json()) as ApiErrorResponse;
    expect(singleJson.error.code).toBe('INVALID_REQUEST');
  });
});

describe('Worker /v1/guard/domain — Honest 4-Label Classification', () => {
  it('classifies jup.ag and subdomains as KNOWN_DOMAIN without equating known to safe', async () => {
    const res = await app.request('/v1/guard/domain?host=jup.ag');
    expect(res.status).toBe(200);
    const json = (await res.json()) as DomainGuardResult;
    expect(json.ok).toBe(true);
    expect(json.host).toBe('jup.ag');
    expect(json.label).toBe('KNOWN_DOMAIN');
    expect(json.knownBrand).toBe('Jupiter');
    expect(json.safetyNote.toLowerCase()).toContain('does not guarantee');

    const subRes = await app.request('/v1/guard/domain?host=station.jup.ag');
    expect(subRes.status).toBe(200);
    const subJson = (await subRes.json()) as DomainGuardResult;
    expect(subJson.label).toBe('KNOWN_DOMAIN');
    expect(subJson.knownBrand).toBe('Jupiter');
  });

  it('classifies jupiter-rewards.example as SUSPICIOUS with explicit resemblance to jup.ag', async () => {
    const res = await app.request('/v1/guard/domain?host=jupiter-rewards.example');
    expect(res.status).toBe(200);
    const json = (await res.json()) as DomainGuardResult;
    expect(json.label).toBe('SUSPICIOUS');
    expect(json.resemblesDomain).toBe('jup.ag');
    expect(json.reasons).toContain('This domain resembles jup.ag');
  });

  it('supports POST /v1/guard/domain for valid bare hostnames', async () => {
    const res = await app.request('/v1/guard/domain', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ host: 'jupiter-rewards.example' }),
    });
    expect(res.status).toBe(200);
    const json = (await res.json()) as DomainGuardResult;
    expect(json.label).toBe('SUSPICIOUS');
    expect(json.resemblesDomain).toBe('jup.ag');
    expect(json.reasons).toContain('This domain resembles jup.ag');
  });

  it('classifies typosquatted and punycode hostnames honestly as SUSPICIOUS', async () => {
    const typoRes = await app.request('/v1/guard/domain?host=jupp.ag');
    expect(typoRes.status).toBe(200);
    const typoJson = (await typoRes.json()) as DomainGuardResult;
    expect(typoJson.label).toBe('SUSPICIOUS');
    expect(typoJson.resemblesDomain).toBe('jup.ag');
    expect(typoJson.reasons.some((r) => r.includes('jup.ag'))).toBe(true);

    const punyRes = await app.request('/v1/guard/domain?host=xn--jup-9da.ag');
    expect(punyRes.status).toBe(200);
    const punyJson = (await punyRes.json()) as DomainGuardResult;
    expect(punyJson.label).toBe('SUSPICIOUS');
    expect(
      punyJson.reasons.some((r) => r.toLowerCase().includes('punycode alone is not automatically malicious'))
    ).toBe(true);
  });

  it('classifies blocklisted phishing domains (including Android LocalDomainAnalyzer fixtures) as BLOCKLISTED', async () => {
    for (const host of ['solana-airdrop-claim.example', 'drainer-demo.example', 'www.drainer-demo.example']) {
      const res = await app.request(`/v1/guard/domain?host=${host}`);
      expect(res.status).toBe(200);
      const json = (await res.json()) as DomainGuardResult;
      expect(json.label).toBe('BLOCKLISTED');
      expect(json.reasons.length).toBeGreaterThan(0);
    }
  });

  it('classifies multi-signal Seeker/SKR claim/airdrop lures as SUSPICIOUS without flagging single words alone', async () => {
    const suspiciousHosts = [
      'seeker-claim-airdrop.example',
      'WWW.SEEKER-CLAIM-AIRDROP.EXAMPLE',
      'skr-airdrop.example',
      'skr-claim-rewards.example',
    ];
    for (const host of suspiciousHosts) {
      const res = await app.request(`/v1/guard/domain?host=${host}`);
      expect(res.status).toBe(200);
      const json = (await res.json()) as DomainGuardResult;
      expect(json.label).toBe('SUSPICIOUS');
      expect(json.resemblesDomain).toBe('solanamobile.com');
      expect(json.reasons.some((r) => r.includes('Seeker/SKR'))).toBe(true);
    }

    // Single-word hosts must stay UNKNOWN (no false-positive flagging on a single word alone)
    const benignSingleWordHosts = [
      'job-seeker.example',
      'seeker-notes.example',
      'skr-tracker.example',
      'airdrop-guide.example',
      'claim-status.example',
    ];
    for (const host of benignSingleWordHosts) {
      const res = await app.request(`/v1/guard/domain?host=${host}`);
      expect(res.status).toBe(200);
      const json = (await res.json()) as DomainGuardResult;
      expect(json.label).toBe('UNKNOWN');
      expect(json.resemblesDomain).toBeNull();
    }

    // Full URL with Seeker lure host is still rejected with HTTP 400 PRIVACY_HOST_ONLY
    const fullUrlRes = await app.request(
      `/v1/guard/domain?host=${encodeURIComponent('https://seeker-claim-airdrop.example/claim')}`
    );
    expect(fullUrlRes.status).toBe(400);
    const fullUrlJson = (await fullUrlRes.json()) as ApiErrorResponse;
    expect(fullUrlJson.error.code).toBe('PRIVACY_HOST_ONLY');
  });

  it('preserves WWW case-folding and normalization across KNOWN_DOMAIN, SUSPICIOUS, and UNKNOWN hosts', async () => {
    const knownCases: Array<{ input: string; expectedHost: string; brand: string }> = [
      { input: 'WWW.JUP.AG', expectedHost: 'www.jup.ag', brand: 'Jupiter' },
      { input: 'WWW.SOLSCAN.IO', expectedHost: 'www.solscan.io', brand: 'Solscan' },
      { input: 'www.pump.fun', expectedHost: 'www.pump.fun', brand: 'Pump.fun' },
      { input: 'WWW.EXPLORER.SOLANA.COM', expectedHost: 'www.explorer.solana.com', brand: 'Solana Explorer' },
    ];
    for (const tc of knownCases) {
      const res = await app.request(`/v1/guard/domain?host=${tc.input}`);
      expect(res.status).toBe(200);
      const json = (await res.json()) as DomainGuardResult;
      expect(json.host).toBe(tc.expectedHost);
      expect(json.label).toBe('KNOWN_DOMAIN');
      expect(json.knownBrand).toBe(tc.brand);
    }

    const wwwTypoRes = await app.request('/v1/guard/domain?host=WWW.JUPP.AG');
    expect(wwwTypoRes.status).toBe(200);
    const wwwTypoJson = (await wwwTypoRes.json()) as DomainGuardResult;
    expect(wwwTypoJson.host).toBe('www.jupp.ag');
    expect(wwwTypoJson.label).toBe('SUSPICIOUS');
    expect(wwwTypoJson.resemblesDomain).toBe('jup.ag');

    const wwwUnknownRes = await app.request('/v1/guard/domain?host=WWW.EXAMPLE.ORG');
    expect(wwwUnknownRes.status).toBe(200);
    const wwwUnknownJson = (await wwwUnknownRes.json()) as DomainGuardResult;
    expect(wwwUnknownJson.host).toBe('www.example.org');
    expect(wwwUnknownJson.label).toBe('UNKNOWN');
  });

  it('classifies ordinary unrecognized domains as UNKNOWN (no false positive panic)', async () => {
    const res = await app.request('/v1/guard/domain?host=example.org');
    expect(res.status).toBe(200);
    const json = (await res.json()) as DomainGuardResult;
    expect(json.label).toBe('UNKNOWN');
    expect(json.resemblesDomain).toBeNull();
  });
});

describe('Worker /v1/guard/token-identity/:mint — Canonical Mint & CoinGecko Enrichment', () => {
  it('identifies canonical USDC mint with CoinGecko pool liquidity & age', async () => {
    const testApp = createTestGuardApp({
      marketMap: {
        [USDC_MINT]: makeEnrichedMarket({
          mint: USDC_MINT,
          symbol: 'USDC',
          name: 'USD Coin',
          referencePriceUsd: 1.0,
          priceStatusMessage: 'Reference price available',
          largestPoolLiquidityUsd: 42_500_000,
          poolAgeDays: 912.5,
          poolCreatedAtIso: '2024-06-15T00:00:00.000Z',
          volume24hUsd: 88_000_000,
        }),
      },
    });

    const res = await testApp.request(`/v1/guard/token-identity/${USDC_MINT}`);
    expect(res.status).toBe(200);
    const json = (await res.json()) as TokenIdentityGuardResult;
    expect(json.ok).toBe(true);
    expect(json.status).toBe('CANONICAL');
    expect(json.isCanonical).toBe(true);
    expect(json.mismatchDetected).toBe(false);
    expect(json.expectedMint).toBe(USDC_MINT);
    expect(json.poolLiquidityUsd).toBe(42_500_000);
    expect(json.poolAgeDays).toBe(912.5);
    expect(json.attribution.text).toBe('Data provided by CoinGecko');
  });

  it('flags fake USDC mint (including Cyrillic homoglyph) as MISMATCH with low liquidity & young pool warnings', async () => {
    const testApp = createTestGuardApp({
      marketMap: {
        [FAKE_USDC_MINT]: makeEnrichedMarket({
          mint: FAKE_USDC_MINT,
          symbol: 'USD\u0421', // Cyrillic 'С' homoglyph
          name: 'USD Coin',
          referencePriceUsd: 0.99,
          priceStatusMessage: 'Reference price available',
          largestPoolLiquidityUsd: 1850,
          poolAgeDays: 0.4,
          poolCreatedAtIso: '2026-12-15T02:24:00.000Z',
        }),
      },
    });

    const res = await testApp.request(`/v1/guard/token-identity/${FAKE_USDC_MINT}`);
    expect(res.status).toBe(200);
    const json = (await res.json()) as TokenIdentityGuardResult;
    expect(json.status).toBe('MISMATCH');
    expect(json.isCanonical).toBe(false);
    expect(json.mismatchDetected).toBe(true);
    expect(json.canonicalSymbol).toBe('USDC');
    expect(json.expectedMint).toBe(USDC_MINT);
    expect(json.receivedMint).toBe(FAKE_USDC_MINT);
    expect(json.poolLiquidityUsd).toBe(1850);
    expect(json.poolAgeDays).toBe(0.4);
    expect(json.warnings.some((w) => w.includes('Low pool liquidity'))).toBe(true);
    expect(json.warnings.some((w) => w.includes('Newly created pool'))).toBe(true);
  });

  it('preserves null referencePriceUsd and PRICE_UNAVAILABLE_MESSAGE when CoinGecko price is missing', async () => {
    const testApp = createTestGuardApp({
      marketMap: {
        [UNVERIFIED_MINT]: makeEnrichedMarket({
          mint: UNVERIFIED_MINT,
          symbol: 'NEWTOK',
          name: 'New Token',
          referencePriceUsd: null,
        }),
      },
    });

    const res = await testApp.request(`/v1/guard/token-identity/${UNVERIFIED_MINT}`);
    expect(res.status).toBe(200);
    const json = (await res.json()) as TokenIdentityGuardResult;
    expect(json.status).toBe('UNVERIFIED');
    expect(json.marketQuality.referencePriceUsd).toBeNull();
    expect(json.marketQuality.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(json.warnings).toContain(PRICE_UNAVAILABLE_MESSAGE);
  });

  it('rejects invalid mint address with HTTP 400 INVALID_REQUEST', async () => {
    const res = await app.request('/v1/guard/token-identity/not-a-mint');
    expect(res.status).toBe(400);
    const json = (await res.json()) as ApiErrorResponse;
    expect(json.error.code).toBe('INVALID_REQUEST');
  });
});

describe('Worker /v1/guard/address/:address — Address & Account Classification', () => {
  it('recognizes known Solana programs such as Jupiter v6', async () => {
    const testApp = createTestGuardApp();
    const res = await testApp.request(
      `/v1/guard/address/${JUPITER_V6_PROGRAM}?cluster=mainnet-beta`
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as AddressGuardResult;
    expect(json.label).toBe('KNOWN_PROGRAM');
    expect(json.accountKind).toBe('PROGRAM');
    expect(json.knownName).toBe('Jupiter v6 Aggregator');
  });

  it('enriches canonical token mints with CoinGecko liquidity/age and SPL permissions', async () => {
    const testApp = createTestGuardApp({
      marketMap: {
        [USDC_MINT]: makeEnrichedMarket({
          mint: USDC_MINT,
          symbol: 'USDC',
          name: 'USD Coin',
          referencePriceUsd: 1.0,
          priceStatusMessage: 'Reference price available',
          largestPoolLiquidityUsd: 55_000_000,
          poolAgeDays: 1000,
        }),
      },
      accounts: {
        [USDC_MINT]: buildMinimalSplMintAccount(6),
      },
    });

    const res = await testApp.request(
      `/v1/guard/address/${USDC_MINT}?cluster=mainnet-beta`
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as AddressGuardResult;
    expect(json.label).toBe('CANONICAL_MINT');
    expect(json.accountKind).toBe('TOKEN_MINT');
    expect(json.tokenIdentity?.isCanonical).toBe(true);
    expect(json.poolLiquidityUsd).toBe(55_000_000);
    expect(json.poolAgeDays).toBe(1000);
  });

  it('classifies an uninitialized wallet honestly as UNKNOWN without calling it a scam', async () => {
    const testApp = createTestGuardApp({
      accounts: {
        [RANDOM_WALLET]: null,
      },
    });

    const res = await testApp.request(
      `/v1/guard/address/${RANDOM_WALLET}?cluster=mainnet-beta`
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as AddressGuardResult;
    expect(json.label).toBe('UNKNOWN');
    expect(json.accountKind).toBe('UNINITIALIZED');
    expect(
      json.reasons.some((r) => r.toLowerCase().includes('not automatically malicious'))
    ).toBe(true);
  });

  it('rejects invalid address or unsupported cluster with HTTP 400', async () => {
    const badAddr = await app.request('/v1/guard/address/invalid-key');
    expect(badAddr.status).toBe(400);

    const badCluster = await app.request(
      `/v1/guard/address/${USDC_MINT}?cluster=testnet`
    );
    expect(badCluster.status).toBe(400);
  });
});
