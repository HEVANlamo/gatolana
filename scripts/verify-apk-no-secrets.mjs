#!/usr/bin/env node
/**
 * Gatolana Secret & Artifact Scanner (scripts/verify-apk-no-secrets.mjs)
 *
 * Inspects:
 *   1. Built Android APKs (unzipping classes*.dex, AndroidManifest.xml, resources.arsc,
 *      assets/, res/, META-INF/, etc. as UTF-8, UTF-16LE, and raw binary strings).
 *   2. Repository files & forbidden secret filenames (.env, .dev.vars, *.jks, *.keystore, etc.).
 *
 * Exits 0 and prints an exact "0 secrets matched" summary when clean.
 * Exits 1 on any secret match, forbidden secret file, unreadable APK, or missing APK
 * when --require-apk is passed. Never prints full secret values.
 *
 * Usage:
 *   node scripts/verify-apk-no-secrets.mjs [options] [apkPath ...]
 *
 * Options:
 *   --repo-only     Scan repository files only (skip APK auto-discovery)
 *   --apk-only      Scan APK(s) only (skip repository scan)
 *   --require-apk   Exit non-zero if zero APK files are provided or discovered
 */

import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, '..');

const IGNORED_DIRS = new Set([
  '.git',
  'node_modules',
  '.gradle',
  '.kotlin',
  'build',
  '.wrangler',
  '.idea',
  'dist',
]);

const BINARY_EXTENSIONS = new Set([
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.gif',
  '.ico',
  '.bin',
  '.jar',
  '.aar',
  '.apk',
  '.so',
  '.dex',
  '.class',
  '.woff',
  '.woff2',
  '.ttf',
  '.otf',
  '.mp4',
  '.mov',
  '.zip',
  '.gz',
]);

// Construct sensitive token patterns programmatically to avoid self-matching
const TOK_CG_KEY = ['COINGECKO', 'API', 'KEY'].join('_');
const TOK_CF_TOKEN = ['CLOUDFLARE', 'API', 'TOKEN'].join('_');
const TOK_DEMO_KEY = ['DEMO', 'PROPOSER', 'SECRET', 'KEY'].join('_');
const TOK_CG_PREFIX = ['C', 'G', '-'].join('');
const TOK_CFUT_PREFIX = ['cf', 'ut_'].join('');
const TOK_CFAT_PREFIX = ['cf', 'at_'].join('');
const TOK_PEM_BEGIN = ['-----', 'BEGIN '].join('');
const TOK_PEM_END = ['PRIVATE ', 'KEY-----'].join('');

const BASE58_ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
const BASE58_MAP = new Int16Array(128).fill(-1);
for (let i = 0; i < BASE58_ALPHABET.length; i++) {
  BASE58_MAP[BASE58_ALPHABET.charCodeAt(i)] = i;
}

function decodeBase58Length(str) {
  const bytes = [0];
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i);
    if (code >= 128) return -1;
    const val = BASE58_MAP[code];
    if (val < 0) return -1;
    let carry = val;
    for (let j = 0; j < bytes.length; j++) {
      carry += bytes[j] * 58;
      bytes[j] = carry & 0xff;
      carry >>= 8;
    }
    while (carry > 0) {
      bytes.push(carry & 0xff);
      carry >>= 8;
    }
  }
  let leadingZeros = 0;
  for (let i = 0; i < str.length && str[i] === '1'; i++) leadingZeros++;
  return leadingZeros + (bytes.length === 1 && bytes[0] === 0 && leadingZeros > 0 ? 0 : bytes.length);
}

function redactSecret(raw) {
  const s = String(raw || '').replace(/\s+/g, ' ').trim();
  if (s.length <= 8) return '***';
  return `${s.slice(0, 6)}***(${s.length} chars)`;
}

function isSyntheticTestPlaceholder(value) {
  return /(?:TEST|SYNTHETIC|MOCK|FAKE|DUMMY|PLACEHOLDER|EXAMPLE|REDACTED|SAMPLE)/i.test(value);
}

function isTestFilePath(relPath) {
  const norm = relPath.replace(/\\/g, '/');
  return (
    norm.startsWith('worker/test/') ||
    norm.startsWith('app/src/test/') ||
    norm.startsWith('app/src/androidTest/') ||
    norm.includes('.test.') ||
    norm.includes('Test.kt')
  );
}

function isSelfScript(relPath) {
  return relPath.replace(/\\/g, '/') === 'scripts/verify-apk-no-secrets.mjs';
}

/* -------------------------------------------------------------------------
 * Pure Node.js ZIP / APK Reader (Central Directory + Stored/Deflate)
 * ----------------------------------------------------------------------- */
function parseZipEntries(buffer) {
  const entries = [];
  // Locate End of Central Directory (EOCD) signature 0x06054b50 from tail
  const minEocdSize = 22;
  const maxCommentLen = 65535;
  const searchStart = Math.max(0, buffer.length - minEocdSize - maxCommentLen);
  let eocdOffset = -1;
  for (let i = buffer.length - minEocdSize; i >= searchStart; i--) {
    if (buffer.readUInt32LE(i) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset < 0) {
    throw new Error('Invalid APK/ZIP archive: End of Central Directory record not found.');
  }

  const totalEntries = buffer.readUInt16LE(eocdOffset + 10);
  const cdSize = buffer.readUInt32LE(eocdOffset + 12);
  const cdOffset = buffer.readUInt32LE(eocdOffset + 16);

  if (cdOffset + cdSize > buffer.length) {
    throw new Error('Invalid APK/ZIP archive: Central Directory exceeds file bounds.');
  }

  let cursor = cdOffset;
  for (let idx = 0; idx < totalEntries && cursor + 46 <= cdOffset + cdSize; idx++) {
    if (buffer.readUInt32LE(cursor) !== 0x02014b50) {
      throw new Error(`Invalid APK/ZIP Central Directory header at offset ${cursor}.`);
    }
    const compressionMethod = buffer.readUInt16LE(cursor + 10);
    const compressedSize = buffer.readUInt32LE(cursor + 20);
    const nameLen = buffer.readUInt16LE(cursor + 28);
    const extraLen = buffer.readUInt16LE(cursor + 30);
    const commentLen = buffer.readUInt16LE(cursor + 32);
    const localHeaderOffset = buffer.readUInt32LE(cursor + 42);
    const name = buffer.subarray(cursor + 46, cursor + 46 + nameLen).toString('utf8');
    cursor += 46 + nameLen + extraLen + commentLen;

    if (name.endsWith('/')) continue;

    if (localHeaderOffset + 30 > buffer.length) {
      throw new Error(`Invalid local header offset for APK entry ${name}.`);
    }
    if (buffer.readUInt32LE(localHeaderOffset) !== 0x04034b50) {
      throw new Error(`Invalid local file header signature for APK entry ${name}.`);
    }
    const localNameLen = buffer.readUInt16LE(localHeaderOffset + 26);
    const localExtraLen = buffer.readUInt16LE(localHeaderOffset + 28);
    const dataStart = localHeaderOffset + 30 + localNameLen + localExtraLen;
    const dataEnd = dataStart + compressedSize;
    if (dataEnd > buffer.length) {
      throw new Error(`Compressed entry ${name} exceeds APK file length.`);
    }

    const compressedSlice = buffer.subarray(dataStart, dataEnd);
    let content;
    if (compressionMethod === 0) {
      content = compressedSlice;
    } else if (compressionMethod === 8) {
      content = zlib.inflateRawSync(compressedSlice);
    } else {
      // Unknown compression method; scan compressed slice raw so we don't skip silently
      content = compressedSlice;
    }
    entries.push({ name, content });
  }

  return entries;
}

/* -------------------------------------------------------------------------
 * Pattern Definitions
 * ----------------------------------------------------------------------- */
const SHARED_LITERAL_RULES = [
  {
    id: 'coingecko-api-key-literal',
    regex: new RegExp(`\\b${TOK_CG_PREFIX}[A-Za-z0-9_-]{16,}\\b`, 'g'),
    allowSyntheticInTests: true,
  },
  {
    id: 'cloudflare-api-token-literal',
    regex: new RegExp(`\\b(?:${TOK_CFUT_PREFIX}|${TOK_CFAT_PREFIX})[A-Za-z0-9_-]{16,}\\b`, 'g'),
    allowSyntheticInTests: false,
  },
  {
    id: 'pem-private-key',
    regex: new RegExp(`${TOK_PEM_BEGIN}(?:[A-Z0-9 ]{0,24})?${TOK_PEM_END}`, 'g'),
    allowSyntheticInTests: false,
  },
  {
    id: 'github-pat-literal',
    regex: /\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b/g,
    allowSyntheticInTests: false,
  },
  {
    id: 'aws-access-key-literal',
    regex: /\bAKIA[0-9A-Z]{16}\b/g,
    allowSyntheticInTests: false,
  },
  {
    id: 'solana-64byte-secret-array',
    regex: /\[\s*(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\s*,\s*){63}(?:25[0-5]|2[0-4]\d|1?\d?\d)\s*\]/g,
    allowSyntheticInTests: false,
  },
];

const APK_STRICT_TOKEN_RULES = [
  {
    id: 'apk-forbidden-coingecko-key-ref',
    regex: new RegExp(`\\b${TOK_CG_KEY}\\b`, 'gi'),
  },
  {
    id: 'apk-forbidden-cloudflare-token-ref',
    regex: new RegExp(`\\b${TOK_CF_TOKEN}\\b`, 'gi'),
  },
  {
    id: 'apk-forbidden-demo-proposer-ref',
    regex: new RegExp(`\\b${TOK_DEMO_KEY}\\b`, 'gi'),
  },
  {
    id: 'apk-forbidden-coingecko-header',
    regex: /\bx-cg-(?:pro|demo)-api-key\b/gi,
  },
  {
    id: 'apk-forbidden-coingecko-pro-host',
    regex: /\bpro-api\.coingecko\.com\b/gi,
  },
];

const REPO_SECRET_ASSIGNMENT_REGEX = new RegExp(
  `\\b(${TOK_CG_KEY}|${TOK_CF_TOKEN}|${TOK_DEMO_KEY}|RELEASE_STORE_PASSWORD|RELEASE_KEY_PASSWORD|GATOLANA_KEYSTORE_PASSWORD|GATOLANA_KEY_PASSWORD)[ \\t]*[:=][ \\t]*["']?([^"'\\s\\r\\n,;})]+)`,
  'g'
);

const REPO_BASE58_SECRET_ASSIGN_REGEX =
  /\b(?:SECRET_KEY|PRIVATE_KEY|KEYPAIR|PROPOSER_KEY|SIGNER_SECRET|DEMO_PROPOSER_SECRET_KEY)\w*[ \t]*[:=][ \t]*["']([1-9A-HJ-NP-Za-km-z]{85,90})["']/gi;

const APK_BASE58_64B_REGEX = /(?<![A-Za-z0-9/_.$;:-])[1-9A-HJ-NP-Za-km-z]{87,88}(?![A-Za-z0-9/_.$;:-])/g;

function isSafeEnvReferenceValue(val) {
  const v = val.trim();
  if (!v) return true;
  if (
    v === '""' ||
    v === "''" ||
    v === 'string' ||
    v === 'undefined' ||
    v === 'null' ||
    v === 'true' ||
    v === 'false'
  ) {
    return true;
  }
  if (
    v.startsWith('${') ||
    v.startsWith('$') ||
    v.startsWith('<') ||
    v.startsWith('process.env') ||
    v.startsWith('System.getenv') ||
    v.startsWith('project.findProperty') ||
    v.startsWith('env.') ||
    v.startsWith('env?.') ||
    v.startsWith('c.env') ||
    v.startsWith('Boolean(') ||
    v.startsWith('synthetic') ||
    v.startsWith('your-') ||
    v.startsWith('your_')
  ) {
    return true;
  }
  return false;
}

/* -------------------------------------------------------------------------
 * APK Scanning
 * ----------------------------------------------------------------------- */
function scanTextForApkHits(text, sourceLabel, hits) {
  for (const rule of SHARED_LITERAL_RULES) {
    rule.regex.lastIndex = 0;
    let m;
    while ((m = rule.regex.exec(text)) !== null) {
      hits.push({
        target: sourceLabel,
        rule: rule.id,
        sample: redactSecret(m[0]),
      });
    }
  }

  for (const rule of APK_STRICT_TOKEN_RULES) {
    rule.regex.lastIndex = 0;
    let m;
    while ((m = rule.regex.exec(text)) !== null) {
      hits.push({
        target: sourceLabel,
        rule: rule.id,
        sample: redactSecret(m[0]),
      });
    }
  }

  // Check Base58 64-byte secret key candidates in APK text/resources/DEX
  APK_BASE58_64B_REGEX.lastIndex = 0;
  let b58;
  while ((b58 = APK_BASE58_64B_REGEX.exec(text)) !== null) {
    const candidate = b58[0];
    // Ignore degenerate repeated-character strings
    if (/^(.)\1+$/.test(candidate)) continue;
    // Ignore pure lowercase/uppercase words without digits (e.g. long concatenated class names)
    if (!/[1-9]/.test(candidate) || !/[a-z]/.test(candidate) || !/[A-Z]/.test(candidate)) continue;
    if (decodeBase58Length(candidate) === 64) {
      hits.push({
        target: sourceLabel,
        rule: 'apk-base58-64byte-secret',
        sample: redactSecret(candidate),
      });
    }
  }
}

function scanApkFile(apkPath) {
  const absPath = path.resolve(apkPath);
  const relLabel = path.relative(ROOT_DIR, absPath) || absPath;
  const rawBuf = fs.readFileSync(absPath);
  const entries = parseZipEntries(rawBuf);
  const hits = [];

  for (const entry of entries) {
    // Skip native stripped shared libs & compressed raster images to avoid binary noise,
    // while always scanning classes*.dex, AndroidManifest.xml, resources.arsc, assets/, res/, META-INF/
    const ext = path.extname(entry.name).toLowerCase();
    const isBinaryImage = ['.png', '.webp', '.jpg', '.jpeg', '.gif', '.ttf', '.otf'].includes(ext);
    if (isBinaryImage) continue;

    const entryLabel = `${relLabel}!/${entry.name}`;
    const latin1Text = entry.content.toString('latin1');
    scanTextForApkHits(latin1Text, entryLabel, hits);

    // Android binary XML (AndroidManifest.xml, res/**/*.xml) and resources.arsc can store UTF-16LE strings
    if (
      entry.name === 'AndroidManifest.xml' ||
      entry.name === 'resources.arsc' ||
      entry.name.endsWith('.xml') ||
      entry.name.startsWith('assets/')
    ) {
      const utf16Text = entry.content.toString('utf16le');
      scanTextForApkHits(utf16Text, `${entryLabel}[utf16le]`, hits);
    }
  }

  // Also scan raw archive bytes in case anything sits in ZIP comments or extra fields
  scanTextForApkHits(rawBuf.toString('latin1'), `${relLabel}[raw]`, hits);

  return { entryCount: entries.length, hits };
}

/* -------------------------------------------------------------------------
 * Repository Scanning
 * ----------------------------------------------------------------------- */
function isForbiddenSecretFile(filename) {
  const lower = filename.toLowerCase();
  if (lower === '.env' || lower === '.dev.vars' || lower === 'keystore.properties') {
    return true;
  }
  if (lower.startsWith('.env.') && lower !== '.env.example') {
    return true;
  }
  if (
    lower.endsWith('.jks') ||
    lower.endsWith('.keystore') ||
    lower.endsWith('.pem') ||
    lower.endsWith('.p12') ||
    lower.endsWith('.pfx')
  ) {
    return true;
  }
  return false;
}

function walkRepo(dir, files, forbiddenFiles) {
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  for (const entry of entries) {
    const fullPath = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (IGNORED_DIRS.has(entry.name)) continue;
      walkRepo(fullPath, files, forbiddenFiles);
    } else if (entry.isFile()) {
      const relPath = path.relative(ROOT_DIR, fullPath);
      if (isForbiddenSecretFile(entry.name)) {
        forbiddenFiles.push(relPath);
        continue;
      }
      const ext = path.extname(entry.name).toLowerCase();
      if (BINARY_EXTENSIONS.has(ext)) continue;
      files.push({ fullPath, relPath });
    }
  }
}

function scanRepo() {
  const files = [];
  const forbiddenFiles = [];
  walkRepo(ROOT_DIR, files, forbiddenFiles);

  const hits = [];

  for (const forbidden of forbiddenFiles) {
    hits.push({
      target: forbidden,
      rule: 'forbidden-secret-file',
      sample: path.basename(forbidden),
    });
  }

  for (const { fullPath, relPath } of files) {
    if (isSelfScript(relPath)) continue;
    let content;
    try {
      const stat = fs.statSync(fullPath);
      if (stat.size > 4 * 1024 * 1024) continue;
      content = fs.readFileSync(fullPath, 'utf8');
    } catch {
      continue;
    }

    const inTestFile = isTestFilePath(relPath);

    // 1. Shared literal patterns
    for (const rule of SHARED_LITERAL_RULES) {
      rule.regex.lastIndex = 0;
      let m;
      while ((m = rule.regex.exec(content)) !== null) {
        if (inTestFile && rule.allowSyntheticInTests && isSyntheticTestPlaceholder(m[0])) {
          continue;
        }
        hits.push({
          target: relPath,
          rule: rule.id,
          sample: redactSecret(m[0]),
        });
      }
    }

    // 2. Hardcoded secret env assignments
    REPO_SECRET_ASSIGNMENT_REGEX.lastIndex = 0;
    let assign;
    while ((assign = REPO_SECRET_ASSIGNMENT_REGEX.exec(content)) !== null) {
      const keyName = assign[1];
      const assignedVal = assign[2];
      if (isSafeEnvReferenceValue(assignedVal)) continue;
      if (inTestFile && isSyntheticTestPlaceholder(assignedVal)) continue;
      hits.push({
        target: relPath,
        rule: `hardcoded-${keyName.toLowerCase()}`,
        sample: `${keyName}=${redactSecret(assignedVal)}`,
      });
    }

    // 3. Base58 64-byte secret key assigned to a secret/key variable
    REPO_BASE58_SECRET_ASSIGN_REGEX.lastIndex = 0;
    let b58Assign;
    while ((b58Assign = REPO_BASE58_SECRET_ASSIGN_REGEX.exec(content)) !== null) {
      const candidate = b58Assign[1];
      if (decodeBase58Length(candidate) === 64) {
        hits.push({
          target: relPath,
          rule: 'base58-64byte-secret-assignment',
          sample: redactSecret(candidate),
        });
      }
    }
  }

  return { fileCount: files.length, hits };
}

function discoverBuiltApks() {
  const apkDir = path.join(ROOT_DIR, 'app', 'build', 'outputs', 'apk');
  const found = [];
  if (!fs.existsSync(apkDir)) return found;

  function recurse(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        recurse(full);
      } else if (entry.isFile() && entry.name.toLowerCase().endsWith('.apk')) {
        found.push(full);
      }
    }
  }
  recurse(apkDir);
  return found.sort();
}

function expandApkArgs(args) {
  const resolved = [];
  for (const arg of args) {
    const abs = path.resolve(arg);
    if (!fs.existsSync(abs)) {
      throw new Error(`APK path does not exist: ${arg}`);
    }
    const stat = fs.statSync(abs);
    if (stat.isDirectory()) {
      const stack = [abs];
      while (stack.length > 0) {
        const cur = stack.pop();
        for (const entry of fs.readdirSync(cur, { withFileTypes: true })) {
          const full = path.join(cur, entry.name);
          if (entry.isDirectory()) stack.push(full);
          else if (entry.isFile() && entry.name.toLowerCase().endsWith('.apk')) resolved.push(full);
        }
      }
    } else {
      resolved.push(abs);
    }
  }
  return Array.from(new Set(resolved)).sort();
}

/* -------------------------------------------------------------------------
 * CLI Entrypoint
 * ----------------------------------------------------------------------- */
function main() {
  const rawArgs = process.argv.slice(2);
  let repoOnly = false;
  let apkOnly = false;
  let requireApk = false;
  const positional = [];

  for (const arg of rawArgs) {
    if (arg === '--repo-only') repoOnly = true;
    else if (arg === '--apk-only') apkOnly = true;
    else if (arg === '--require-apk') requireApk = true;
    else if (arg === '-h' || arg === '--help') {
      console.log('Usage: node scripts/verify-apk-no-secrets.mjs [--repo-only|--apk-only|--require-apk] [apkPaths...]');
      process.exit(0);
    } else if (arg.startsWith('-')) {
      console.error(`Unknown option: ${arg}`);
      process.exit(1);
    } else {
      positional.push(arg);
    }
  }

  if (repoOnly && apkOnly) {
    console.error('Cannot combine --repo-only and --apk-only.');
    process.exit(1);
  }

  const allHits = [];
  let repoFileCount = 0;
  let apkCount = 0;
  let apkEntryCount = 0;

  if (!apkOnly) {
    const repoResult = scanRepo();
    repoFileCount = repoResult.fileCount;
    allHits.push(...repoResult.hits);
  }

  if (!repoOnly) {
    let apkPaths = [];
    try {
      apkPaths = positional.length > 0 ? expandApkArgs(positional) : discoverBuiltApks();
    } catch (err) {
      console.error(`FAIL: ${err.message}`);
      process.exit(1);
    }

    if (requireApk && apkPaths.length === 0) {
      console.error('FAIL: --require-apk was specified, but no .apk files were found.');
      process.exit(1);
    }

    for (const apkPath of apkPaths) {
      try {
        const res = scanApkFile(apkPath);
        apkCount++;
        apkEntryCount += res.entryCount;
        allHits.push(...res.hits);
      } catch (err) {
        console.error(`FAIL: Could not inspect APK ${apkPath}: ${err.message}`);
        process.exit(1);
      }
    }
  }

  if (allHits.length > 0) {
    console.error(`FAIL: ${allHits.length} secret(s) matched (scanned ${repoFileCount} repo files, ${apkCount} APK(s), ${apkEntryCount} APK entries):`);
    for (const hit of allHits) {
      console.error(`  - [${hit.rule}] ${hit.target} -> ${hit.sample}`);
    }
    process.exit(1);
  }

  console.log(
    `PASS: 0 secrets matched (scanned ${repoFileCount} repo files, ${apkCount} APK(s), ${apkEntryCount} APK entries).`
  );
  process.exit(0);
}

main();
