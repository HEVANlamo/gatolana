/**
 * Address & Token Identity Guard service for Gatolana v2.1.
 *
 * Powers:
 *   - GET /v1/guard/address/:address?cluster=mainnet-beta|devnet
 *   - GET /v1/guard/token-identity/:mint[?symbol=...&name=...&cluster=mainnet-beta]
 *
 * Combines:
 *   1. Offline Canonical Solana Mint Registry (zero-width & Cyrillic/Greek homoglyph normalization)
 *   2. Known Solana Program Registry
 *   3. CoinGecko / GeckoTerminal pool liquidity & pool age enrichment (via MarketDataProvider)
 *   4. Safe on-chain account / mint permission inspection (via SolanaRpcAdapter)
 *
 * Honesty rules:
 *   - Unfunded / brand-new addresses are never labeled as scams automatically.
 *   - Missing CoinGecko prices stay `null` with `PRICE_UNAVAILABLE_MESSAGE` (never `$0.00`).
 *   - CoinGecko listing is never presented as a safety endorsement.
 */

import { PublicKey } from '@solana/web3.js';
import { TOKEN_2022_PROGRAM_ID, TOKEN_PROGRAM_ID } from '@solana/spl-token';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type CoinGeckoAttribution,
  type MarketQualityInfo,
  type PermissionItem,
  type SolanaCluster,
} from '../types';
import {
  isValidSolanaAddress,
  toContractMarketQuality,
  type MarketDataProvider,
} from './marketDataProvider';
import {
  inspectTokenMintAccount,
  type SolanaRpcAdapter,
} from '../routes/review';

export interface CanonicalTokenEntry {
  mint: string;
  symbol: string;
  name: string;
  aliases: readonly string[];
  decimals: number;
}

export const CANONICAL_TOKEN_REGISTRY: readonly CanonicalTokenEntry[] = [
  {
    mint: 'So11111111111111111111111111111111111111112',
    symbol: 'SOL',
    name: 'Wrapped SOL',
    aliases: ['WSOL', 'SOLANA'],
    decimals: 9,
  },
  {
    mint: 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v',
    symbol: 'USDC',
    name: 'USD Coin',
    aliases: ['USDCOIN'],
    decimals: 6,
  },
  {
    mint: 'Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB',
    symbol: 'USDT',
    name: 'Tether USD',
    aliases: ['TETHER'],
    decimals: 6,
  },
  {
    mint: 'JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN',
    symbol: 'JUP',
    name: 'Jupiter',
    aliases: [],
    decimals: 6,
  },
  {
    mint: 'DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263',
    symbol: 'BONK',
    name: 'Bonk',
    aliases: [],
    decimals: 5,
  },
  {
    mint: 'EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm',
    symbol: 'WIF',
    name: 'dogwifhat',
    aliases: ['$WIF'],
    decimals: 6,
  },
  {
    mint: '2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo',
    symbol: 'PYUSD',
    name: 'PayPal USD',
    aliases: [],
    decimals: 6,
  },
  {
    mint: 'SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3',
    symbol: 'SKR',
    name: 'Seeker',
    aliases: [],
    decimals: 6,
  },
  {
    mint: '27G8MtK7VtTcCHkpASjSDdkWWYfoqT6ggEuKidVJidD4',
    symbol: 'JLP',
    name: 'Jupiter Perps LP',
    aliases: [],
    decimals: 6,
  },
  {
    mint: 'mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So',
    symbol: 'mSOL',
    name: 'Marinade staked SOL',
    aliases: ['MSOL'],
    decimals: 9,
  },
  {
    mint: 'J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn',
    symbol: 'jitoSOL',
    name: 'Jito Staked SOL',
    aliases: ['JITOSOL'],
    decimals: 9,
  },
  {
    mint: '4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R',
    symbol: 'RAY',
    name: 'Raydium',
    aliases: [],
    decimals: 6,
  },
  {
    mint: 'orcaEKTdK7LKz57vaAYr9QeNsVEPfiu6QeMU1kektZE',
    symbol: 'ORCA',
    name: 'Orca',
    aliases: [],
    decimals: 6,
  },
  {
    mint: '7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr',
    symbol: 'POPCAT',
    name: 'Popcat',
    aliases: [],
    decimals: 9,
  },
  {
    mint: '9BB6NFEcjBCtnNLFko2FqVQBq8HHM13kCyYcdQbgpump',
    symbol: 'FARTCOIN',
    name: 'Fartcoin',
    aliases: [],
    decimals: 6,
  },
  {
    mint: '6p6xgHyF7AeE6TZkSmFsko444wqoP15icUSqi2jfGiPN',
    symbol: 'TRUMP',
    name: 'OFFICIAL TRUMP',
    aliases: [],
    decimals: 6,
  },
  {
    mint: '2zMMhcVQEXDtdE4vsFS7S7D5oUodfJHE8vd1gnBouauv',
    symbol: 'PENGU',
    name: 'Pudgy Penguins',
    aliases: [],
    decimals: 6,
  },
  {
    mint: '3NZ9JMVBmGAqocybic2c7LQCJScmgsAZ6vQqTDzcqmJh',
    symbol: 'WBTC',
    name: 'Wrapped BTC (Portal)',
    aliases: [],
    decimals: 8,
  },
  {
    mint: '7vfCXTUXx5WJV5JADk17DUJ4ksgau7utNKj4b963voxs',
    symbol: 'WETH',
    name: 'Wrapped Ether (Portal)',
    aliases: [],
    decimals: 8,
  },
];

interface KnownProgramEntry {
  address: string;
  name: string;
  category: string;
}

const KNOWN_SOLANA_PROGRAMS: readonly KnownProgramEntry[] = [
  { address: '11111111111111111111111111111111', name: 'System Program', category: 'core' },
  { address: TOKEN_PROGRAM_ID.toBase58(), name: 'SPL Token Program', category: 'token' },
  { address: TOKEN_2022_PROGRAM_ID.toBase58(), name: 'SPL Token-2022 Program', category: 'token' },
  {
    address: 'ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL',
    name: 'Associated Token Account Program',
    category: 'token',
  },
  {
    address: 'ComputeBudget111111111111111111111111111111',
    name: 'Compute Budget Program',
    category: 'core',
  },
  {
    address: 'MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr',
    name: 'SPL Memo Program',
    category: 'core',
  },
  {
    address: 'SQDS4ep65T869zMMBKyuUq6aD6EgTu8psMjkvj52pCf',
    name: 'Squads v4 Multisig Program',
    category: 'multisig',
  },
  {
    address: 'JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4',
    name: 'Jupiter v6 Aggregator',
    category: 'dex',
  },
  {
    address: '675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8',
    name: 'Raydium AMM v4',
    category: 'dex',
  },
  {
    address: 'whirLbMiicVdio4qvUfM5KAg6Ct8VwpYzGff3uctyCc',
    name: 'Orca Whirlpool',
    category: 'dex',
  },
  {
    address: '6EF8rrecthR5Dkzon8Nwu78hRvfCKubJ14M5uBEwF6P',
    name: 'Pump.fun Program',
    category: 'launchpad',
  },
];

const SYSTEM_PROGRAM_ID = '11111111111111111111111111111111';
const LOW_LIQUIDITY_THRESHOLD_USD = 10_000;
const NEW_POOL_AGE_DAYS_THRESHOLD = 7;
const RPC_LOOKUP_TIMEOUT_MS = 4500;

const HOMOGLYPH_MAP: Record<string, string> = {
  '\u0410': 'A', '\u0430': 'A',
  '\u0412': 'B', '\u0432': 'B',
  '\u0421': 'C', '\u0441': 'C',
  '\u0415': 'E', '\u0435': 'E',
  '\u041d': 'H', '\u043d': 'H',
  '\u0406': 'I', '\u0456': 'I',
  '\u0408': 'J', '\u0458': 'J',
  '\u041a': 'K', '\u043a': 'K',
  '\u041c': 'M', '\u043c': 'M',
  '\u041e': 'O', '\u043e': 'O',
  '\u0420': 'P', '\u0440': 'P',
  '\u0405': 'S', '\u0455': 'S',
  '\u0422': 'T', '\u0442': 'T',
  '\u0425': 'X', '\u0445': 'X',
  '\u0423': 'Y', '\u0443': 'Y',
  '\u0391': 'A', '\u03b1': 'A',
  '\u0392': 'B',
  '\u0395': 'E',
  '\u0397': 'H',
  '\u0399': 'I', '\u03b9': 'I',
  '\u039a': 'K', '\u03ba': 'K',
  '\u039c': 'M',
  '\u039d': 'N',
  '\u039f': 'O', '\u03bf': 'O',
  '\u03a1': 'P', '\u03c1': 'P',
  '\u03a4': 'T',
  '\u03a7': 'X',
};

const ZERO_WIDTH_RE = /[\u200b-\u200f\u202a-\u202e\u2060\ufeff\u00ad]/g;

export type TokenIdentityStatus = 'CANONICAL' | 'MISMATCH' | 'UNVERIFIED';

export interface TokenIdentityGuardResult {
  ok: true;
  mint: string;
  cluster: SolanaCluster;
  status: TokenIdentityStatus;
  isCanonical: boolean;
  mismatchDetected: boolean;
  observedSymbol: string | null;
  observedName: string | null;
  canonicalSymbol: string | null;
  canonicalName: string | null;
  expectedMint: string | null;
  receivedMint: string;
  marketQuality: MarketQualityInfo;
  poolLiquidityUsd: number | null;
  poolAgeDays: number | null;
  poolCreatedAtIso: string | null;
  reasons: string[];
  warnings: string[];
  attribution: CoinGeckoAttribution;
  checkedAtIso: string;
}

export type AddressGuardLabel =
  | 'KNOWN_PROGRAM'
  | 'CANONICAL_MINT'
  | 'UNKNOWN'
  | 'SUSPICIOUS';

export type SolanaAccountKind =
  | 'PROGRAM'
  | 'TOKEN_MINT'
  | 'TOKEN_ACCOUNT'
  | 'WALLET'
  | 'PROGRAM_ACCOUNT'
  | 'UNINITIALIZED'
  | 'UNKNOWN';

export interface AddressGuardResult {
  ok: true;
  address: string;
  cluster: SolanaCluster;
  label: AddressGuardLabel;
  accountKind: SolanaAccountKind;
  knownName: string | null;
  knownCategory: string | null;
  ownerProgram: string | null;
  executable: boolean | null;
  lamports: number | null;
  tokenIdentity: {
    status: TokenIdentityStatus;
    isCanonical: boolean;
    mismatchDetected: boolean;
    canonicalSymbol: string | null;
    expectedMint: string | null;
  } | null;
  marketQuality: MarketQualityInfo | null;
  poolLiquidityUsd: number | null;
  poolAgeDays: number | null;
  existingTokenPermissions: PermissionItem[];
  reasons: string[];
  warnings: string[];
  safetyNote: string;
  attribution: CoinGeckoAttribution;
  checkedAtIso: string;
}

export function normalizeTokenSymbolOrName(raw: string | null | undefined): string {
  if (!raw) return '';
  const stripped = raw.replace(ZERO_WIDTH_RE, '').normalize('NFKC');
  let mapped = '';
  for (const ch of stripped) {
    mapped += HOMOGLYPH_MAP[ch] ?? ch;
  }
  return mapped.trim().replace(/\s+/g, ' ').toUpperCase();
}

export function findCanonicalTokenByMint(mint: string): CanonicalTokenEntry | null {
  const trimmed = mint.trim();
  return CANONICAL_TOKEN_REGISTRY.find((entry) => entry.mint === trimmed) ?? null;
}

export function findCanonicalTokenByLabel(
  symbol: string | null | undefined,
  name?: string | null | undefined
): CanonicalTokenEntry | null {
  const normSym = normalizeTokenSymbolOrName(symbol).replace(/^\$/, '');
  const normName = normalizeTokenSymbolOrName(name);

  if (normSym.length > 0) {
    for (const entry of CANONICAL_TOKEN_REGISTRY) {
      if (normalizeTokenSymbolOrName(entry.symbol) === normSym) {
        return entry;
      }
      if (entry.aliases.some((alias) => normalizeTokenSymbolOrName(alias).replace(/^\$/, '') === normSym)) {
        return entry;
      }
    }
  }

  if (normName.length > 0) {
    for (const entry of CANONICAL_TOKEN_REGISTRY) {
      if (normalizeTokenSymbolOrName(entry.name) === normName) {
        return entry;
      }
    }
  }

  return null;
}

export function findKnownProgram(address: string): KnownProgramEntry | null {
  return KNOWN_SOLANA_PROGRAMS.find((entry) => entry.address === address.trim()) ?? null;
}

function createUnavailableMarketQuality(
  mint: string,
  cluster: SolanaCluster,
  tier: 'keyless' | 'pro',
  fetchedAtIso: string
): MarketQualityInfo {
  const canonical = findCanonicalTokenByMint(mint);
  return {
    mint,
    symbol: canonical?.symbol ?? null,
    name: canonical?.name ?? null,
    referencePriceUsd: null,
    priceStatusMessage: PRICE_UNAVAILABLE_MESSAGE,
    priceChange24hPct: null,
    largestPoolLiquidityUsd: null,
    poolAgeDays: null,
    poolCreatedAtIso: null,
    volume24hUsd: null,
    top10HolderSharePct: null,
    recentTradeCount24h: null,
    dataTier: tier,
    sourceCluster: cluster,
    fetchedAtIso,
    attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
  };
}

function collectMarketWarnings(marketQuality: MarketQualityInfo): string[] {
  const warnings: string[] = [];
  if (marketQuality.referencePriceUsd === null) {
    warnings.push(PRICE_UNAVAILABLE_MESSAGE);
  }
  if (
    marketQuality.largestPoolLiquidityUsd !== null &&
    marketQuality.largestPoolLiquidityUsd < LOW_LIQUIDITY_THRESHOLD_USD
  ) {
    warnings.push(
      `Low pool liquidity ($${Math.round(marketQuality.largestPoolLiquidityUsd).toLocaleString('en-US')} USD).`
    );
  }
  if (
    marketQuality.poolAgeDays !== null &&
    marketQuality.poolAgeDays < NEW_POOL_AGE_DAYS_THRESHOLD
  ) {
    warnings.push(
      `Newly created pool (${marketQuality.poolAgeDays.toFixed(1)} days old).`
    );
  }
  return warnings;
}

async function fetchMarketQualitySafe(
  provider: MarketDataProvider | null,
  mint: string,
  cluster: SolanaCluster,
  nowIso: string
): Promise<{ marketQuality: MarketQualityInfo; extraWarnings: string[] }> {
  if (!provider) {
    return {
      marketQuality: createUnavailableMarketQuality(mint, cluster, 'keyless', nowIso),
      extraWarnings: [],
    };
  }
  try {
    const enriched = await provider.getTokenMarketQuality(mint, {
      includeTokenInfo: false,
      includePoolDetails: false,
      includeHolderAnalytics: false,
    });
    const contract = toContractMarketQuality(enriched);
    return {
      marketQuality: {
        ...contract,
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      },
      extraWarnings: enriched.warnings,
    };
  } catch {
    return {
      marketQuality: createUnavailableMarketQuality(mint, cluster, provider.tier, nowIso),
      extraWarnings: ['CoinGecko market enrichment temporarily unavailable.'],
    };
  }
}

export async function inspectTokenIdentity(params: {
  mint: string;
  claimedSymbol?: string | null;
  claimedName?: string | null;
  cluster?: SolanaCluster;
  provider?: MarketDataProvider | null;
  now?: () => Date;
}): Promise<TokenIdentityGuardResult> {
  const mint = params.mint.trim();
  if (!isValidSolanaAddress(mint)) {
    throw new Error('Invalid Solana mint address.');
  }

  const cluster: SolanaCluster = params.cluster ?? 'mainnet-beta';
  const nowIso = (params.now ?? (() => new Date()))().toISOString();

  const { marketQuality, extraWarnings } = await fetchMarketQualitySafe(
    params.provider ?? null,
    mint,
    cluster,
    nowIso
  );

  const canonicalByMint = findCanonicalTokenByMint(mint);
  const observedSymbol = params.claimedSymbol?.trim() || marketQuality.symbol || canonicalByMint?.symbol || null;
  const observedName = params.claimedName?.trim() || marketQuality.name || canonicalByMint?.name || null;

  const warnings = Array.from(new Set([...collectMarketWarnings(marketQuality), ...extraWarnings]));
  const reasons: string[] = [];

  if (canonicalByMint) {
    reasons.push(
      `Matches canonical ${canonicalByMint.symbol} (${canonicalByMint.name}) mint on Solana.`
    );
    return {
      ok: true,
      mint,
      cluster,
      status: 'CANONICAL',
      isCanonical: true,
      mismatchDetected: false,
      observedSymbol,
      observedName,
      canonicalSymbol: canonicalByMint.symbol,
      canonicalName: canonicalByMint.name,
      expectedMint: canonicalByMint.mint,
      receivedMint: mint,
      marketQuality,
      poolLiquidityUsd: marketQuality.largestPoolLiquidityUsd,
      poolAgeDays: marketQuality.poolAgeDays,
      poolCreatedAtIso: marketQuality.poolCreatedAtIso,
      reasons,
      warnings,
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      checkedAtIso: nowIso,
    };
  }

  // Check if claimed or market-returned symbol/name impersonates a canonical token
  const impersonated =
    findCanonicalTokenByLabel(params.claimedSymbol, params.claimedName) ??
    findCanonicalTokenByLabel(marketQuality.symbol, marketQuality.name);

  if (impersonated && impersonated.mint !== mint) {
    const displayLabel = observedSymbol ?? observedName ?? impersonated.symbol;
    reasons.push(
      `Token identity mismatch: "${displayLabel}" matches canonical ${impersonated.symbol} (${impersonated.mint}), but received mint is ${mint}.`
    );
    warnings.unshift(
      `Token identity mismatch: expected ${impersonated.mint} for ${impersonated.symbol}, received ${mint}.`
    );

    return {
      ok: true,
      mint,
      cluster,
      status: 'MISMATCH',
      isCanonical: false,
      mismatchDetected: true,
      observedSymbol,
      observedName,
      canonicalSymbol: impersonated.symbol,
      canonicalName: impersonated.name,
      expectedMint: impersonated.mint,
      receivedMint: mint,
      marketQuality,
      poolLiquidityUsd: marketQuality.largestPoolLiquidityUsd,
      poolAgeDays: marketQuality.poolAgeDays,
      poolCreatedAtIso: marketQuality.poolCreatedAtIso,
      reasons,
      warnings: Array.from(new Set(warnings)),
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      checkedAtIso: nowIso,
    };
  }

  reasons.push(
    'Mint is not in the canonical Solana token registry and does not collide with a canonical symbol.'
  );
  return {
    ok: true,
    mint,
    cluster,
    status: 'UNVERIFIED',
    isCanonical: false,
    mismatchDetected: false,
    observedSymbol,
    observedName,
    canonicalSymbol: null,
    canonicalName: null,
    expectedMint: null,
    receivedMint: mint,
    marketQuality,
    poolLiquidityUsd: marketQuality.largestPoolLiquidityUsd,
    poolAgeDays: marketQuality.poolAgeDays,
    poolCreatedAtIso: marketQuality.poolCreatedAtIso,
    reasons,
    warnings,
    attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
    checkedAtIso: nowIso,
  };
}

function classifyAccountKind(
  address: string,
  accountInfo: { owner: PublicKey; executable: boolean; data: Uint8Array; lamports: number } | null
): SolanaAccountKind {
  if (!accountInfo) {
    return 'UNINITIALIZED';
  }
  if (accountInfo.executable || findKnownProgram(address)) {
    return 'PROGRAM';
  }
  const ownerStr = accountInfo.owner.toBase58();
  const isSpl = ownerStr === TOKEN_PROGRAM_ID.toBase58();
  const isToken2022 = ownerStr === TOKEN_2022_PROGRAM_ID.toBase58();

  if (isSpl) {
    if (accountInfo.data.length === 82) return 'TOKEN_MINT';
    if (accountInfo.data.length === 165) return 'TOKEN_ACCOUNT';
  }
  if (isToken2022) {
    if (accountInfo.data.length === 82) return 'TOKEN_MINT';
    if (accountInfo.data.length === 165) return 'TOKEN_ACCOUNT';
    if (accountInfo.data.length >= 166) {
      const accountType = accountInfo.data[165];
      if (accountType === 1) return 'TOKEN_MINT';
      if (accountType === 2) return 'TOKEN_ACCOUNT';
    }
  }
  if (ownerStr === SYSTEM_PROGRAM_ID) {
    return 'WALLET';
  }
  return 'PROGRAM_ACCOUNT';
}

export async function inspectAddressGuard(params: {
  address: string;
  cluster?: SolanaCluster;
  provider?: MarketDataProvider | null;
  rpc?: SolanaRpcAdapter | null;
  now?: () => Date;
}): Promise<AddressGuardResult> {
  const address = params.address.trim();
  if (!isValidSolanaAddress(address)) {
    throw new Error('Invalid Solana address.');
  }

  const cluster: SolanaCluster = params.cluster ?? 'mainnet-beta';
  const now = params.now ?? (() => new Date());
  const checkedAtIso = now().toISOString();

  const knownProgram = findKnownProgram(address);
  const canonicalMint = findCanonicalTokenByMint(address);
  const reasons: string[] = [];
  const warnings: string[] = [];

  // Safely inspect on-chain account when an RPC adapter is available
  let accountInfo: Awaited<ReturnType<SolanaRpcAdapter['getAccountInfo']>> = null;
  let rpcChecked = false;
  if (params.rpc) {
    let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
    try {
      const pubkey = new PublicKey(address);
      accountInfo = await Promise.race([
        params.rpc.getAccountInfo(pubkey),
        new Promise<never>((_, reject) => {
          timeoutHandle = setTimeout(
            () => reject(new Error('Solana RPC account lookup timed out')),
            RPC_LOOKUP_TIMEOUT_MS
          );
        }),
      ]);
      rpcChecked = true;
    } catch {
      warnings.push('On-chain account lookup temporarily unavailable via RPC.');
    } finally {
      if (timeoutHandle !== undefined) {
        clearTimeout(timeoutHandle);
      }
    }
  }

  const accountKind: SolanaAccountKind = knownProgram
    ? 'PROGRAM'
    : canonicalMint && !rpcChecked
      ? 'TOKEN_MINT'
      : rpcChecked
        ? classifyAccountKind(address, accountInfo)
        : 'UNKNOWN';

  if (knownProgram) {
    reasons.push(`Recognized Solana program: ${knownProgram.name}.`);
    return {
      ok: true,
      address,
      cluster,
      label: 'KNOWN_PROGRAM',
      accountKind: 'PROGRAM',
      knownName: knownProgram.name,
      knownCategory: knownProgram.category,
      ownerProgram: accountInfo?.owner.toBase58() ?? null,
      executable: accountInfo?.executable ?? true,
      lamports: accountInfo?.lamports ?? null,
      tokenIdentity: null,
      marketQuality: null,
      poolLiquidityUsd: null,
      poolAgeDays: null,
      existingTokenPermissions: [],
      reasons,
      warnings,
      safetyNote:
        'Recognized Solana program address. Always review exact instruction arguments and asset changes before signing.',
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      checkedAtIso,
    };
  }

  // Token mint path (canonical mint OR on-chain SPL/Token-2022 mint)
  if (canonicalMint || accountKind === 'TOKEN_MINT') {
    const identity = await inspectTokenIdentity({
      mint: address,
      cluster,
      provider: params.provider,
      now,
    });

    let existingTokenPermissions: PermissionItem[] = [];
    if (accountInfo) {
      const inspected = inspectTokenMintAccount(new PublicKey(address), accountInfo);
      existingTokenPermissions = inspected.existingTokenPermissions;
      warnings.push(...inspected.warnings);
    }

    const label: AddressGuardLabel = identity.isCanonical
      ? 'CANONICAL_MINT'
      : identity.mismatchDetected
        ? 'SUSPICIOUS'
        : 'UNKNOWN';

    reasons.push(...identity.reasons);
    warnings.push(...identity.warnings);

    const safetyNote = identity.isCanonical
      ? 'Canonical Solana token mint. Market data provided by CoinGecko is informational and not a safety guarantee.'
      : identity.mismatchDetected
        ? 'Mint impersonates a canonical token symbol or name. Verify the exact mint address before interacting.'
        : 'Unverified token mint. Review liquidity, pool age, and existing mint permissions carefully.';

    return {
      ok: true,
      address,
      cluster,
      label,
      accountKind: 'TOKEN_MINT',
      knownName: identity.canonicalName ?? identity.observedName,
      knownCategory: identity.isCanonical ? 'canonical-token' : 'token-mint',
      ownerProgram: accountInfo?.owner.toBase58() ?? null,
      executable: accountInfo?.executable ?? false,
      lamports: accountInfo?.lamports ?? null,
      tokenIdentity: {
        status: identity.status,
        isCanonical: identity.isCanonical,
        mismatchDetected: identity.mismatchDetected,
        canonicalSymbol: identity.canonicalSymbol,
        expectedMint: identity.expectedMint,
      },
      marketQuality: identity.marketQuality,
      poolLiquidityUsd: identity.poolLiquidityUsd,
      poolAgeDays: identity.poolAgeDays,
      existingTokenPermissions,
      reasons: Array.from(new Set(reasons)),
      warnings: Array.from(new Set(warnings)),
      safetyNote,
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      checkedAtIso,
    };
  }

  // Non-mint accounts (wallet, uninitialized, token account, or unknown program account)
  if (accountKind === 'UNINITIALIZED') {
    reasons.push(
      'Account has no on-chain state or SOL balance yet on this cluster. A new address is not automatically malicious; confirm the recipient directly.'
    );
  } else if (accountKind === 'WALLET') {
    reasons.push('Standard System Program wallet account on-chain.');
  } else if (accountKind === 'TOKEN_ACCOUNT') {
    reasons.push('SPL Token or Token-2022 holder account.');
  } else if (accountKind === 'PROGRAM_ACCOUNT') {
    reasons.push(
      `Program-owned account (owner: ${accountInfo?.owner.toBase58() ?? 'unknown'}).`
    );
  } else {
    reasons.push('Address is not in the known Solana program or canonical mint registries.');
  }

  return {
    ok: true,
    address,
    cluster,
    label: 'UNKNOWN',
    accountKind,
    knownName: null,
    knownCategory: null,
    ownerProgram: accountInfo?.owner.toBase58() ?? null,
    executable: accountInfo?.executable ?? null,
    lamports: accountInfo?.lamports ?? null,
    tokenIdentity: null,
    marketQuality: null,
    poolLiquidityUsd: null,
    poolAgeDays: null,
    existingTokenPermissions: [],
    reasons,
    warnings: Array.from(new Set(warnings)),
    safetyNote:
      'Unrecognized address. Verify the exact public key out-of-band before sending funds or granting permissions.',
    attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
    checkedAtIso,
  };
}
