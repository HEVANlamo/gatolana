/**
 * Privacy-first hostname-only domain classification service for Gatolana v2.2.0.
 *
 * Strict privacy guarantees:
 *   - Accepts ONLY bare hostnames (e.g., `jup.ag`, `jupiter-rewards.example`).
 *   - Rejects ANY input containing URL schemes (`://`), paths (`/` or `\`),
 *     query strings (`?`), fragments (`#`), userinfo (`@`), or encoded path/query
 *     delimiters with `DomainGuardError('PRIVACY_HOST_ONLY', ...)` (`HTTP 400`).
 *   - Never echoes or logs rejected full URLs in error responses.
 *
 * Honest 4-label taxonomy aligned with Android `LocalDomainAnalyzer`:
 *   - KNOWN_DOMAIN : Recognized Solana ecosystem domain (never equated to "safe").
 *   - UNKNOWN      : Unrecognized domain without multi-signal impersonation or bait triggers.
 *   - SUSPICIOUS   : Resembles a recognized domain, combines Seeker/SKR wording with
 *                    claim/airdrop lure terms (never on a single word alone), uses
 *                    Punycode/homoglyphs, uses high-risk credential/drainer wording,
 *                    or uses a raw IP literal.
 *   - BLOCKLISTED  : Matches a known phishing or malicious blocklist entry.
 */

export type DomainGuardLabel =
  | 'KNOWN_DOMAIN'
  | 'UNKNOWN'
  | 'SUSPICIOUS'
  | 'BLOCKLISTED';

export interface DomainGuardResult {
  ok: true;
  host: string;
  label: DomainGuardLabel;
  knownBrand: string | null;
  knownCategory: string | null;
  resemblesDomain: string | null;
  reasons: string[];
  privacyNotice: string;
  safetyNote: string;
  checkedAtIso: string;
}

export class DomainGuardError extends Error {
  public readonly statusCode: number;
  public readonly code: 'PRIVACY_HOST_ONLY' | 'INVALID_REQUEST';
  public readonly retryable = false;

  constructor(code: 'PRIVACY_HOST_ONLY' | 'INVALID_REQUEST', message: string) {
    super(message);
    this.name = 'DomainGuardError';
    this.statusCode = 400;
    this.code = code;
  }
}

export const PRIVACY_HOST_ONLY_MESSAGE =
  'Full URLs, paths, query strings, and fragments are rejected. Send only the bare hostname (for example, "jup.ag").';

export const DOMAIN_GUARD_PRIVACY_NOTICE =
  'Hostname-only check. Full URLs, paths, and query strings are rejected and never logged.';

interface KnownDomainEntry {
  domain: string;
  brand: string;
  category: string;
  allowSubdomains: boolean;
}

const KNOWN_SOLANA_DOMAINS: readonly KnownDomainEntry[] = [
  { domain: 'jup.ag', brand: 'Jupiter', category: 'dex', allowSubdomains: true },
  { domain: 'pump.fun', brand: 'Pump.fun', category: 'launchpad', allowSubdomains: true },
  { domain: 'raydium.io', brand: 'Raydium', category: 'dex', allowSubdomains: true },
  { domain: 'orca.so', brand: 'Orca', category: 'dex', allowSubdomains: true },
  { domain: 'meteora.ag', brand: 'Meteora', category: 'dex', allowSubdomains: true },
  { domain: 'dexscreener.com', brand: 'DexScreener', category: 'analytics', allowSubdomains: true },
  { domain: 'birdeye.so', brand: 'Birdeye', category: 'analytics', allowSubdomains: true },
  { domain: 'geckoterminal.com', brand: 'GeckoTerminal', category: 'analytics', allowSubdomains: true },
  { domain: 'coingecko.com', brand: 'CoinGecko', category: 'analytics', allowSubdomains: true },
  { domain: 'solscan.io', brand: 'Solscan', category: 'explorer', allowSubdomains: true },
  { domain: 'explorer.solana.com', brand: 'Solana Explorer', category: 'explorer', allowSubdomains: false },
  { domain: 'solana.fm', brand: 'SolanaFM', category: 'explorer', allowSubdomains: true },
  { domain: 'rugcheck.xyz', brand: 'RugCheck', category: 'security', allowSubdomains: true },
  { domain: 'gmgn.ai', brand: 'GMGN', category: 'analytics', allowSubdomains: true },
  { domain: 'axiom.trade', brand: 'Axiom', category: 'trading', allowSubdomains: true },
  { domain: 'photon-sol.tinyastro.io', brand: 'Photon', category: 'trading', allowSubdomains: false },
  { domain: 'magiceden.io', brand: 'Magic Eden', category: 'nft', allowSubdomains: true },
  { domain: 'tensor.trade', brand: 'Tensor', category: 'nft', allowSubdomains: true },
  { domain: 'squads.so', brand: 'Squads', category: 'multisig', allowSubdomains: true },
  { domain: 'drift.trade', brand: 'Drift', category: 'defi', allowSubdomains: true },
  { domain: 'kamino.finance', brand: 'Kamino', category: 'defi', allowSubdomains: true },
  { domain: 'marginfi.com', brand: 'marginfi', category: 'defi', allowSubdomains: true },
  { domain: 'jito.network', brand: 'Jito', category: 'staking', allowSubdomains: true },
  { domain: 'marinade.finance', brand: 'Marinade', category: 'staking', allowSubdomains: true },
  { domain: 'phantom.app', brand: 'Phantom', category: 'wallet', allowSubdomains: true },
  { domain: 'phantom.com', brand: 'Phantom', category: 'wallet', allowSubdomains: true },
  { domain: 'solflare.com', brand: 'Solflare', category: 'wallet', allowSubdomains: true },
  { domain: 'backpack.app', brand: 'Backpack', category: 'wallet', allowSubdomains: true },
  { domain: 'solana.com', brand: 'Solana', category: 'ecosystem', allowSubdomains: true },
  { domain: 'solanamobile.com', brand: 'Solana Mobile', category: 'ecosystem', allowSubdomains: true },
  {
    domain: 'gatolana-worker.hiehie3829.workers.dev',
    brand: 'Gatolana',
    category: 'review',
    allowSubdomains: false,
  },
];

interface BlocklistedDomainEntry {
  domain: string;
  reason: string;
  resemblesDomain: string | null;
}

const BLOCKLISTED_DOMAINS: readonly BlocklistedDomainEntry[] = [
  {
    domain: 'solana-airdrop-claim.example',
    reason: 'Hostname matches a known phishing blocklist fixture targeting Solana airdrop claims.',
    resemblesDomain: 'solana.com',
  },
  {
    domain: 'phantom-wallet-restore.example',
    reason: 'Hostname matches a known phishing blocklist fixture impersonating Phantom.',
    resemblesDomain: 'phantom.app',
  },
  {
    domain: 'jup-claim-airdrop.example',
    reason: 'Hostname matches a known phishing blocklist fixture impersonating jup.ag.',
    resemblesDomain: 'jup.ag',
  },
  {
    domain: 'drainer-test.example',
    reason: 'Hostname matches a known wallet-drainer test blocklist entry.',
    resemblesDomain: null,
  },
  {
    domain: 'drainer-demo.example',
    reason: 'Hostname matches a known wallet-drainer demo blocklist entry.',
    resemblesDomain: null,
  },
  {
    domain: 'solana-drainer-demo.invalid',
    reason: 'Hostname matches a known wallet-drainer demo blocklist entry.',
    resemblesDomain: 'solana.com',
  },
  {
    domain: 'phishing-demo.invalid',
    reason: 'Hostname matches a known phishing demo blocklist entry.',
    resemblesDomain: null,
  },
  {
    domain: 'phantom-seed-verify.invalid',
    reason: 'Hostname matches a known phishing demo blocklist entry impersonating Phantom.',
    resemblesDomain: 'phantom.app',
  },
  {
    domain: 'solflare-restore-seed.invalid',
    reason: 'Hostname matches a known phishing demo blocklist entry impersonating Solflare.',
    resemblesDomain: 'solflare.com',
  },
  {
    domain: 'jup-claim-drainer.invalid',
    reason: 'Hostname matches a known phishing demo blocklist entry impersonating jup.ag.',
    resemblesDomain: 'jup.ag',
  },
  {
    domain: 'claim-jup-airdrop.com',
    reason: 'Hostname is on the Gatolana phishing blocklist (impersonates jup.ag).',
    resemblesDomain: 'jup.ag',
  },
  {
    domain: 'jupiter-airdrop-claim.com',
    reason: 'Hostname is on the Gatolana phishing blocklist (impersonates jup.ag).',
    resemblesDomain: 'jup.ag',
  },
  {
    domain: 'phantom-wallet-verify.com',
    reason: 'Hostname is on the Gatolana phishing blocklist (impersonates phantom.app).',
    resemblesDomain: 'phantom.app',
  },
  {
    domain: 'solflare-airdrop.com',
    reason: 'Hostname is on the Gatolana phishing blocklist (impersonates solflare.com).',
    resemblesDomain: 'solflare.com',
  },
  {
    domain: 'raydium-claim.com',
    reason: 'Hostname is on the Gatolana phishing blocklist (impersonates raydium.io).',
    resemblesDomain: 'raydium.io',
  },
];

interface ProtectedBrandRule {
  tokens: readonly string[];
  officialDomain: string;
  brand: string;
}

const PROTECTED_BRAND_RULES: readonly ProtectedBrandRule[] = [
  { tokens: ['jupiter', 'jup'], officialDomain: 'jup.ag', brand: 'Jupiter' },
  { tokens: ['phantom'], officialDomain: 'phantom.app', brand: 'Phantom' },
  { tokens: ['solflare'], officialDomain: 'solflare.com', brand: 'Solflare' },
  { tokens: ['raydium'], officialDomain: 'raydium.io', brand: 'Raydium' },
  { tokens: ['pumpfun', 'pump-fun'], officialDomain: 'pump.fun', brand: 'Pump.fun' },
  { tokens: ['squads'], officialDomain: 'squads.so', brand: 'Squads' },
  { tokens: ['solscan'], officialDomain: 'solscan.io', brand: 'Solscan' },
  { tokens: ['birdeye'], officialDomain: 'birdeye.so', brand: 'Birdeye' },
  { tokens: ['dexscreener'], officialDomain: 'dexscreener.com', brand: 'DexScreener' },
  { tokens: ['geckoterminal'], officialDomain: 'geckoterminal.com', brand: 'GeckoTerminal' },
  { tokens: ['coingecko'], officialDomain: 'coingecko.com', brand: 'CoinGecko' },
  { tokens: ['backpack'], officialDomain: 'backpack.app', brand: 'Backpack' },
  { tokens: ['meteora'], officialDomain: 'meteora.ag', brand: 'Meteora' },
  { tokens: ['orca'], officialDomain: 'orca.so', brand: 'Orca' },
  { tokens: ['kamino'], officialDomain: 'kamino.finance', brand: 'Kamino' },
  { tokens: ['drift'], officialDomain: 'drift.trade', brand: 'Drift' },
  { tokens: ['jito'], officialDomain: 'jito.network', brand: 'Jito' },
  { tokens: ['marinade'], officialDomain: 'marinade.finance', brand: 'Marinade' },
  { tokens: ['magiceden', 'magic-eden'], officialDomain: 'magiceden.io', brand: 'Magic Eden' },
  { tokens: ['tensor'], officialDomain: 'tensor.trade', brand: 'Tensor' },
  { tokens: ['solanamobile'], officialDomain: 'solanamobile.com', brand: 'Solana Mobile' },
  { tokens: ['solana'], officialDomain: 'solana.com', brand: 'Solana' },
];

/**
 * Multi-signal Seeker / SKR ecosystem lure terms.
 * Never flag a domain as SUSPICIOUS on a single token alone (e.g. `job-seeker.example`
 * or `skr-tracker.example` stay `UNKNOWN`); require pairing with claim/airdrop/lure terms.
 */
const SEEKER_ECOSYSTEM_TOKENS: readonly string[] = ['seeker', 'skr'];

const HIGH_RISK_CREDENTIAL_KEYWORDS: readonly string[] = [
  'drainer',
  'rectify',
  'seedphrase',
  'seed-phrase',
  'restore-wallet',
  'verify-wallet',
  'sync-wallet',
  'connect-wallet',
];

const SOFT_BAIT_KEYWORDS: readonly string[] = [
  'airdrop',
  'claim',
  'reward',
  'rewards',
  'giveaway',
  'bonus',
  'eligibility',
  'allocation',
  'presale',
  'free-mint',
  'bonus-sol',
];

const CONFUSABLE_CHAR_MAP: Record<string, string> = {
  // Cyrillic lookalikes
  '\u0430': 'a',
  '\u0435': 'e',
  '\u043e': 'o',
  '\u0440': 'p',
  '\u0441': 'c',
  '\u0443': 'y',
  '\u0445': 'x',
  '\u0456': 'i',
  '\u0458': 'j',
  '\u0455': 's',
  '\u04cf': 'l',
  '\u043a': 'k',
  '\u043c': 'm',
  '\u0442': 't',
  // Greek lookalikes
  '\u03b1': 'a',
  '\u03bf': 'o',
  '\u03c1': 'p',
  '\u03b9': 'i',
  '\u03ba': 'k',
  '\u03bd': 'v',
};

const ENCODED_URL_DELIM_RE = /%(?:2f|3f|3a|23|40|5c)/i;
const IPV4_RE = /^(?:\d{1,3}\.){3}\d{1,3}$/;
const ASCII_HOSTNAME_LABEL_RE = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
const NON_ASCII_RE = /[^\x20-\x7e]/;

/**
 * Strictly validates that `rawHost` is a bare hostname and NOT a full URL, path, or query.
 * Throws `DomainGuardError('PRIVACY_HOST_ONLY', ...)` for any URL/path/query/fragment input,
 * without ever echoing the rejected value.
 */
export function validateBareHostname(rawHost: unknown): string {
  if (typeof rawHost !== 'string') {
    throw new DomainGuardError(
      'INVALID_REQUEST',
      'A bare hostname string is required in the "host" parameter.'
    );
  }

  const trimmed = rawHost.trim();
  if (trimmed.length === 0) {
    throw new DomainGuardError(
      'INVALID_REQUEST',
      'A bare hostname string is required in the "host" parameter.'
    );
  }

  // Reject full URLs, paths, queries, fragments, userinfo, backslashes, ports, or encoded delimiters.
  if (
    trimmed.includes('://') ||
    trimmed.includes('/') ||
    trimmed.includes('\\') ||
    trimmed.includes('?') ||
    trimmed.includes('#') ||
    trimmed.includes('@') ||
    trimmed.includes(':') ||
    ENCODED_URL_DELIM_RE.test(trimmed)
  ) {
    throw new DomainGuardError('PRIVACY_HOST_ONLY', PRIVACY_HOST_ONLY_MESSAGE);
  }

  // Reject whitespace or ASCII control characters inside the hostname.
  if (/[\s\u0000-\u001f\u007f]/.test(trimmed)) {
    throw new DomainGuardError(
      'INVALID_REQUEST',
      'Hostname must not contain whitespace or control characters.'
    );
  }

  const normalized = trimmed.replace(/\.+$/, '').toLowerCase();
  if (normalized.length === 0 || normalized.length > 253) {
    throw new DomainGuardError(
      'INVALID_REQUEST',
      'Hostname must be between 1 and 253 characters.'
    );
  }

  const labels = normalized.split('.');
  if (labels.length < 2) {
    throw new DomainGuardError(
      'INVALID_REQUEST',
      'Hostname must include a domain and top-level label (for example, "jup.ag").'
    );
  }

  for (const label of labels) {
    if (label.length === 0 || label.length > 63) {
      throw new DomainGuardError(
        'INVALID_REQUEST',
        'Hostname contains an empty or overly long label.'
      );
    }
    if (label.startsWith('-') || label.endsWith('-')) {
      throw new DomainGuardError(
        'INVALID_REQUEST',
        'Hostname labels cannot begin or end with a hyphen.'
      );
    }
    if (!NON_ASCII_RE.test(label) && !ASCII_HOSTNAME_LABEL_RE.test(label)) {
      throw new DomainGuardError(
        'INVALID_REQUEST',
        'Hostname contains invalid characters.'
      );
    }
  }

  return normalized;
}

function isIpv4Literal(host: string): boolean {
  if (!IPV4_RE.test(host)) {
    return false;
  }
  return host.split('.').every((octet) => {
    const n = Number(octet);
    return Number.isInteger(n) && n >= 0 && n <= 255;
  });
}

function normalizeConfusables(input: string): string {
  let out = '';
  for (const ch of input.normalize('NFKC').toLowerCase()) {
    out += CONFUSABLE_CHAR_MAP[ch] ?? ch;
  }
  return out;
}

function normalizeLeet(input: string): string {
  return normalizeConfusables(input)
    .replace(/0/g, 'o')
    .replace(/1/g, 'l')
    .replace(/3/g, 'e')
    .replace(/5/g, 's');
}

function levenshteinDistance(a: string, b: string): number {
  if (a === b) return 0;
  if (a.length === 0) return b.length;
  if (b.length === 0) return a.length;

  const prev = new Array<number>(b.length + 1);
  const curr = new Array<number>(b.length + 1);
  for (let j = 0; j <= b.length; j++) {
    prev[j] = j;
  }

  for (let i = 1; i <= a.length; i++) {
    curr[0] = i;
    const chA = a[i - 1];
    for (let j = 1; j <= b.length; j++) {
      const cost = chA === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(
        prev[j]! + 1,
        curr[j - 1]! + 1,
        prev[j - 1]! + cost
      );
    }
    for (let j = 0; j <= b.length; j++) {
      prev[j] = curr[j]!;
    }
  }
  return prev[b.length]!;
}

function stripLeadingWww(host: string): string {
  const labels = host.split('.');
  if (labels.length >= 3 && labels[0] === 'www') {
    return labels.slice(1).join('.');
  }
  return host;
}

function matchKnownDomain(host: string): KnownDomainEntry | null {
  const normalized = stripLeadingWww(host);
  for (const entry of KNOWN_SOLANA_DOMAINS) {
    if (host === entry.domain || normalized === entry.domain) {
      return entry;
    }
    if (
      entry.allowSubdomains &&
      (host.endsWith(`.${entry.domain}`) || normalized.endsWith(`.${entry.domain}`))
    ) {
      return entry;
    }
  }
  return null;
}

function matchBlocklistedDomain(host: string): BlocklistedDomainEntry | null {
  const normalized = stripLeadingWww(host);
  for (const entry of BLOCKLISTED_DOMAINS) {
    if (
      host === entry.domain ||
      normalized === entry.domain ||
      host.endsWith(`.${entry.domain}`) ||
      normalized.endsWith(`.${entry.domain}`)
    ) {
      return entry;
    }
  }
  return null;
}

function getRegistrableCore(host: string): string {
  const parts = host.split('.');
  if (parts.length <= 2) {
    return host;
  }
  return parts.slice(-2).join('.');
}

function getSecondLevelLabel(host: string): string {
  const parts = host.split('.');
  return parts.length >= 2 ? parts[parts.length - 2]! : host;
}

function tokenizeHost(host: string): string[] {
  return host
    .split(/[.-]+/)
    .map((part) => part.trim())
    .filter((part) => part.length > 0);
}

function findLookalikeMatch(host: string): {
  officialDomain: string;
  reason: string;
} | null {
  const confusableNormalized = normalizeConfusables(host);
  const leetNormalized = normalizeLeet(host);
  const tokens = tokenizeHost(confusableNormalized);
  const leetTokens = tokenizeHost(leetNormalized);

  // 1. Direct homoglyph match against a known domain (e.g., Cyrillic "јup.ag" -> "jup.ag")
  if (confusableNormalized !== host) {
    const homoglyphKnown = matchKnownDomain(confusableNormalized);
    if (homoglyphKnown) {
      return {
        officialDomain: homoglyphKnown.domain,
        reason: `This domain resembles ${homoglyphKnown.domain} using lookalike Unicode characters.`,
      };
    }
  }

  // 2. Embedded official domain inside a third-party domain (e.g. "jup.ag.evil.example")
  for (const entry of KNOWN_SOLANA_DOMAINS) {
    if (
      host !== entry.domain &&
      !host.endsWith(`.${entry.domain}`) &&
      (confusableNormalized.includes(entry.domain) ||
        confusableNormalized.includes(entry.domain.replace(/\./g, '-')))
    ) {
      return {
        officialDomain: entry.domain,
        reason: `This domain resembles ${entry.domain}`,
      };
    }
  }

  // 3. Protected brand keyword inside a non-official hostname (e.g., "jupiter-rewards.example")
  for (const rule of PROTECTED_BRAND_RULES) {
    for (const token of rule.tokens) {
      const exactSegmentMatch =
        tokens.includes(token) ||
        leetTokens.includes(token) ||
        confusableNormalized.includes(token);
      if (!exactSegmentMatch) {
        continue;
      }
      // Avoid noisy short substring false positives for 3-4 letter brands (e.g., "jup" inside "jupiters" is fine,
      // but "orca" inside "porcelain" should require token boundary or prefix/suffix).
      if (token.length <= 4) {
        const boundaryMatch =
          tokens.includes(token) ||
          leetTokens.includes(token) ||
          tokens.some((t) => t.startsWith(token) || t.endsWith(token));
        if (!boundaryMatch) {
          continue;
        }
      }
      return {
        officialDomain: rule.officialDomain,
        reason: `This domain resembles ${rule.officialDomain}`,
      };
    }
  }

  // 4. Typosquatting Levenshtein check against known domains & SLDs
  const registrableCore = getRegistrableCore(confusableNormalized);
  const sld = getSecondLevelLabel(confusableNormalized);
  const leetCore = getRegistrableCore(leetNormalized);
  const leetSld = getSecondLevelLabel(leetNormalized);

  for (const entry of KNOWN_SOLANA_DOMAINS) {
    if (entry.domain.split('.').length > 2) {
      continue;
    }
    const officialSld = getSecondLevelLabel(entry.domain);

    const fullDist = Math.min(
      levenshteinDistance(registrableCore, entry.domain),
      levenshteinDistance(leetCore, entry.domain)
    );
    const maxFullDist = entry.domain.length <= 6 ? 1 : 2;
    if (fullDist > 0 && fullDist <= maxFullDist) {
      return {
        officialDomain: entry.domain,
        reason: `This domain resembles ${entry.domain}`,
      };
    }

    if (officialSld.length >= 5) {
      const sldDist = Math.min(
        levenshteinDistance(sld, officialSld),
        levenshteinDistance(leetSld, officialSld)
      );
      if (sldDist > 0 && sldDist <= 1) {
        return {
          officialDomain: entry.domain,
          reason: `This domain resembles ${entry.domain}`,
        };
      }
    }
  }

  return null;
}

interface KeywordSignals {
  seekerTokens: string[];
  highRiskKeywords: string[];
  softBaitKeywords: string[];
}

function findKeywordSignals(host: string): KeywordSignals {
  const canonical = stripLeadingWww(host);
  const normalized = normalizeConfusables(canonical);
  const tokens = new Set(tokenizeHost(normalized));
  const leetTokens = new Set(tokenizeHost(normalizeLeet(canonical)));

  const seekerTokens: string[] = [];
  for (const kw of SEEKER_ECOSYSTEM_TOKENS) {
    if (tokens.has(kw) || leetTokens.has(kw)) {
      seekerTokens.push(kw);
    }
  }

  const highRiskKeywords: string[] = [];
  for (const kw of HIGH_RISK_CREDENTIAL_KEYWORDS) {
    if (kw.includes('-')) {
      if (normalized.includes(kw)) {
        highRiskKeywords.push(kw);
      }
    } else if (tokens.has(kw)) {
      highRiskKeywords.push(kw);
    }
  }

  const softBaitKeywords: string[] = [];
  for (const kw of SOFT_BAIT_KEYWORDS) {
    if (kw.includes('-')) {
      if (normalized.includes(kw)) {
        softBaitKeywords.push(kw);
      }
    } else if (tokens.has(kw)) {
      softBaitKeywords.push(kw);
    }
  }

  return { seekerTokens, highRiskKeywords, softBaitKeywords };
}

export function evaluateDomainGuard(
  rawHost: unknown,
  now: () => Date = () => new Date()
): DomainGuardResult {
  const host = validateBareHostname(rawHost);
  const canonicalHost = stripLeadingWww(host);
  const checkedAtIso = now().toISOString();

  // 1. Blocklist check (highest severity)
  const blocklisted = matchBlocklistedDomain(host);
  if (blocklisted) {
    const reasons = [blocklisted.reason];
    if (blocklisted.resemblesDomain) {
      reasons.push(`This domain resembles ${blocklisted.resemblesDomain}`);
    }
    return {
      ok: true,
      host,
      label: 'BLOCKLISTED',
      knownBrand: null,
      knownCategory: null,
      resemblesDomain: blocklisted.resemblesDomain,
      reasons,
      privacyNotice: DOMAIN_GUARD_PRIVACY_NOTICE,
      safetyNote:
        'Hostname matches a blocklisted phishing domain. Go back and do not connect a wallet or sign requests.',
      checkedAtIso,
    };
  }

  // 2. Known Solana ecosystem domain check
  const known = matchKnownDomain(host);
  if (known) {
    return {
      ok: true,
      host,
      label: 'KNOWN_DOMAIN',
      knownBrand: known.brand,
      knownCategory: known.category,
      resemblesDomain: null,
      reasons: [`Recognized ${known.brand} domain (${known.domain}).`],
      privacyNotice: DOMAIN_GUARD_PRIVACY_NOTICE,
      safetyNote:
        'Recognized Solana ecosystem domain. Known domain status does not guarantee that every token or transaction on this site is safe.',
      checkedAtIso,
    };
  }

  // 3. Suspicious heuristics (lookalike, punycode, non-ASCII, IP literal, multi-signal Seeker/SKR & bait terms)
  const reasons: string[] = [];
  let resemblesDomain: string | null = null;

  const lookalike = findLookalikeMatch(canonicalHost);
  if (lookalike) {
    resemblesDomain = lookalike.officialDomain;
    reasons.push(lookalike.reason);
  }

  if (canonicalHost.split('.').some((label) => label.startsWith('xn--'))) {
    reasons.push(
      'Hostname uses Punycode (IDN) encoding; Punycode alone is not automatically malicious, but verify the domain spelling carefully.'
    );
  } else if (NON_ASCII_RE.test(canonicalHost)) {
    reasons.push(
      'Hostname contains non-ASCII Unicode characters that may visually resemble Latin characters.'
    );
  }

  if (isIpv4Literal(canonicalHost)) {
    reasons.push('Direct IP address host instead of a registered domain name.');
  }

  const keywordSignals = findKeywordSignals(host);

  if (keywordSignals.highRiskKeywords.length > 0) {
    reasons.push(
      `Hostname contains wallet-recovery or drainer wording: ${keywordSignals.highRiskKeywords.join(', ')}.`
    );
  }

  // Multi-signal Seeker / SKR + claim/airdrop lure check (never triggers on a single word alone)
  const combinedLureKeywords = [
    ...keywordSignals.softBaitKeywords,
    ...keywordSignals.highRiskKeywords,
  ];
  const isSeekerLure =
    keywordSignals.seekerTokens.length > 0 && combinedLureKeywords.length > 0;
  if (isSeekerLure) {
    if (!resemblesDomain) {
      resemblesDomain = 'solanamobile.com';
    }
    reasons.push(
      `This domain combines Solana Mobile Seeker/SKR wording (${keywordSignals.seekerTokens.join(', ')}) with claim or airdrop lure terms (${combinedLureKeywords.join(', ')}).`
    );
  } else if (
    keywordSignals.softBaitKeywords.length >= 2 ||
    (keywordSignals.softBaitKeywords.length === 1 && reasons.length > 0)
  ) {
    // Require either 2+ lure terms or an accompanying risk signal (never flag a single soft word alone)
    reasons.push(
      `Hostname contains Web3 bait keyword(s): ${keywordSignals.softBaitKeywords.join(', ')}. Keywords alone do not prove phishing, so verify the source before connecting a wallet.`
    );
  }

  const sld = getSecondLevelLabel(canonicalHost);
  if (sld.split('-').length >= 5) {
    reasons.push('Hostname uses an unusually long hyphenated pattern.');
  }

  if (reasons.length > 0) {
    return {
      ok: true,
      host,
      label: 'SUSPICIOUS',
      knownBrand: null,
      knownCategory: null,
      resemblesDomain,
      reasons,
      privacyNotice: DOMAIN_GUARD_PRIVACY_NOTICE,
      safetyNote:
        'Suspicious hostname signals detected. Verify the exact domain before connecting a wallet or signing.',
      checkedAtIso,
    };
  }

  // 4. Honest UNKNOWN fallback for ordinary unrecognized domains
  return {
    ok: true,
    host,
    label: 'UNKNOWN',
    knownBrand: null,
    knownCategory: null,
    resemblesDomain: null,
    reasons: ['Domain is not in Gatolana’s recognized Solana ecosystem directory or phishing blocklist.'],
    privacyNotice: DOMAIN_GUARD_PRIVACY_NOTICE,
    safetyNote:
      'Unrecognized domain. Review any wallet connection or signature request before approving.',
    checkedAtIso,
  };
}
