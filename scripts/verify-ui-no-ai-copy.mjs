#!/usr/bin/env node
/**
 * Gatolana UI Copy Audit Script (scripts/verify-ui-no-ai-copy.mjs)
 *
 * Scans user-facing UI text literals in:
 *   1. app/src/main/java/**\/*.kt (Kotlin string literals, Text(...), dialog titles/labels,
 *      including multiline raw strings and nested string literals inside ${...} templates,
 *      while ignoring comments, imports, and Kotlin keywords/identifiers like `companion object`
 *      or `java.time.Instant`).
 *   2. app/src/main/res/values/strings.xml (<string> and <item> text values, ignoring XML comments).
 *
 * Forbidden words (case-insensitive word boundaries):
 *   smart, powerful, advanced, seamless, instant, protection,
 *   companion, journey, confidence, comprehensive, intelligence
 *
 * Exits 0 and prints "PASS: 0 forbidden AI copy words found." when clean.
 * Prints exact "file:line:match" for each violation and exits 1 when violations are found.
 *
 * Usage:
 *   node scripts/verify-ui-no-ai-copy.mjs [path ...]
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, '..');

const DEFAULT_KT_DIR = path.join(ROOT_DIR, 'app', 'src', 'main', 'java');
const DEFAULT_STRINGS_XML = path.join(ROOT_DIR, 'app', 'src', 'main', 'res', 'values', 'strings.xml');

const FORBIDDEN_WORDS = [
  'smart',
  'powerful',
  'advanced',
  'seamless',
  'instant',
  'protection',
  'companion',
  'journey',
  'confidence',
  'comprehensive',
  'intelligence',
];

const FORBIDDEN_REGEX = new RegExp(`\\b(?:${FORBIDDEN_WORDS.join('|')})\\b`, 'gi');

function formatRelPath(filePath) {
  const abs = path.resolve(filePath);
  const rel = path.relative(ROOT_DIR, abs);
  if (rel && !rel.startsWith('..') && !path.isAbsolute(rel)) {
    return rel.split(path.sep).join('/');
  }
  return filePath.split(path.sep).join('/');
}

function checkSegmentForViolations(fileLabel, line, text, violations) {
  if (!text) return;
  FORBIDDEN_REGEX.lastIndex = 0;
  let match;
  while ((match = FORBIDDEN_REGEX.exec(text)) !== null) {
    violations.push({
      file: fileLabel,
      line,
      match: match[0],
    });
  }
}

/**
 * Extracts user-facing string literal segments (with exact 1-based line numbers)
 * from Kotlin source code, skipping line/block comments, char literals, and
 * non-literal Kotlin code (including `companion object` and `Instant.now()`).
 */
function scanKotlinSource(source, fileLabel, violations) {
  const len = source.length;
  let i = 0;
  let line = 1;

  function isIdentStart(ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch === '_';
  }

  function isIdentPart(ch) {
    return isIdentStart(ch) || (ch >= '0' && ch <= '9');
  }

  function scanRawString() {
    // Caller positioned just after opening """
    let buf = '';
    let segLine = line;

    const flush = () => {
      if (buf.length > 0) {
        checkSegmentForViolations(fileLabel, segLine, buf, violations);
        buf = '';
      }
    };

    while (i < len) {
      const ch = source[i];

      if (ch === '"') {
        let qCount = 0;
        while (i + qCount < len && source[i + qCount] === '"') {
          qCount++;
        }
        if (qCount >= 3) {
          // Kotlin consumes up to (qCount - 3) quotes as content, final 3 close the literal
          if (qCount > 3) {
            buf += '"'.repeat(qCount - 3);
          }
          i += qCount;
          flush();
          return;
        }
        buf += '"'.repeat(qCount);
        i += qCount;
        continue;
      }

      if (ch === '\n') {
        flush();
        i++;
        line++;
        segLine = line;
        continue;
      }

      if (ch === '$') {
        if (i + 1 < len && source[i + 1] === '{') {
          buf += ' ';
          i += 2;
          scanCodeBlock(true);
          segLine = line;
          continue;
        }
        if (i + 1 < len && isIdentStart(source[i + 1])) {
          buf += ' ';
          i += 2;
          while (i < len && isIdentPart(source[i])) i++;
          continue;
        }
      }

      buf += ch;
      i++;
    }

    flush();
  }

  function scanDoubleQuotedString() {
    // Caller positioned just after opening "
    let buf = '';
    let segLine = line;

    const flush = () => {
      if (buf.length > 0) {
        checkSegmentForViolations(fileLabel, segLine, buf, violations);
        buf = '';
      }
    };

    while (i < len) {
      const ch = source[i];

      if (ch === '"') {
        i++;
        flush();
        return;
      }

      if (ch === '\\') {
        if (i + 1 < len) {
          const next = source[i + 1];
          if (next === 'n' || next === 'r' || next === 't') {
            buf += ' ';
            i += 2;
          } else if (next === 'u' && i + 5 < len) {
            const hex = source.slice(i + 2, i + 6);
            const codePoint = Number.parseInt(hex, 16);
            if (!Number.isNaN(codePoint)) {
              buf += String.fromCharCode(codePoint);
              i += 6;
            } else {
              buf += source.slice(i, i + 2);
              i += 2;
            }
          } else {
            // \", \\, \$, \' etc.
            buf += next;
            if (next === '\n') {
              flush();
              line++;
              segLine = line;
            }
            i += 2;
          }
          continue;
        }
        i++;
        continue;
      }

      if (ch === '\n') {
        flush();
        i++;
        line++;
        segLine = line;
        continue;
      }

      if (ch === '$') {
        if (i + 1 < len && source[i + 1] === '{') {
          buf += ' ';
          i += 2;
          scanCodeBlock(true);
          segLine = line;
          continue;
        }
        if (i + 1 < len && isIdentStart(source[i + 1])) {
          buf += ' ';
          i += 2;
          while (i < len && isIdentPart(source[i])) i++;
          continue;
        }
      }

      buf += ch;
      i++;
    }

    flush();
  }

  function scanCodeBlock(stopAtClosingBrace) {
    let braceDepth = stopAtClosingBrace ? 1 : 0;

    while (i < len) {
      const ch = source[i];
      const next = i + 1 < len ? source[i + 1] : '';

      if (ch === '\n') {
        line++;
        i++;
        continue;
      }

      // Line comment
      if (ch === '/' && next === '/') {
        i += 2;
        while (i < len && source[i] !== '\n') i++;
        continue;
      }

      // Nested block comment
      if (ch === '/' && next === '*') {
        let commentDepth = 1;
        i += 2;
        while (i < len && commentDepth > 0) {
          if (source[i] === '\n') {
            line++;
            i++;
          } else if (source[i] === '/' && i + 1 < len && source[i + 1] === '*') {
            commentDepth++;
            i += 2;
          } else if (source[i] === '*' && i + 1 < len && source[i + 1] === '/') {
            commentDepth--;
            i += 2;
          } else {
            i++;
          }
        }
        continue;
      }

      // Kotlin char literal ('a', '"', '\'')
      if (ch === '\'') {
        i++;
        while (i < len && source[i] !== '\'' && source[i] !== '\n') {
          if (source[i] === '\\' && i + 1 < len) {
            i += 2;
          } else {
            i++;
          }
        }
        if (i < len && source[i] === '\'') i++;
        continue;
      }

      // Triple-quoted raw string
      if (ch === '"' && next === '"' && i + 2 < len && source[i + 2] === '"') {
        i += 3;
        scanRawString();
        continue;
      }

      // Double-quoted string literal
      if (ch === '"') {
        i++;
        scanDoubleQuotedString();
        continue;
      }

      if (stopAtClosingBrace) {
        if (ch === '{') {
          braceDepth++;
          i++;
          continue;
        }
        if (ch === '}') {
          braceDepth--;
          i++;
          if (braceDepth === 0) return;
          continue;
        }
      }

      i++;
    }
  }

  scanCodeBlock(false);
}

function decodeXmlEntities(text) {
  return text
    .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&#x([0-9a-fA-F]+);/g, (_, hex) => String.fromCodePoint(Number.parseInt(hex, 16)))
    .replace(/&#([0-9]+);/g, (_, dec) => String.fromCodePoint(Number.parseInt(dec, 10)))
    .replace(/\\(['"nrt])/g, (_, esc) => (esc === 'n' || esc === 'r' || esc === 't' ? ' ' : esc));
}

function countNewlines(str, endOffset) {
  let count = 0;
  for (let i = 0; i < endOffset; i++) {
    if (str.charCodeAt(i) === 10) count++;
  }
  return count;
}

/**
 * Scans Android strings.xml (<string> and <item> elements), ignoring XML comments
 * and preserving exact 1-based line numbers.
 */
function scanStringsXml(source, fileLabel, violations) {
  // Replace XML comments with spaces while keeping newlines intact for exact line numbers
  const withoutComments = source.replace(/<!--[\s\S]*?-->/g, (comment) =>
    comment.replace(/[^\n]/g, ' ')
  );

  const elementRegex = /<(string|item)\b[^>]*>([\s\S]*?)<\/\1>/gi;
  let m;
  while ((m = elementRegex.exec(withoutComments)) !== null) {
    const fullMatch = m[0];
    const inner = m[2];
    const openTagEnd = fullMatch.indexOf('>') + 1;
    const innerStartOffset = m.index + openTagEnd;
    const startLine = 1 + countNewlines(withoutComments, innerStartOffset);

    const lines = inner.split('\n');
    for (let offset = 0; offset < lines.length; offset++) {
      const decoded = decodeXmlEntities(lines[offset]);
      checkSegmentForViolations(fileLabel, startLine + offset, decoded, violations);
    }
  }
}

function collectFiles(targetPath, ktFiles, xmlFiles) {
  const abs = path.resolve(targetPath);
  if (!fs.existsSync(abs)) {
    throw new Error(`Target path does not exist: ${targetPath}`);
  }
  const stat = fs.statSync(abs);
  if (stat.isFile()) {
    if (abs.endsWith('.kt')) ktFiles.push(abs);
    else if (abs.endsWith('.xml')) xmlFiles.push(abs);
    return;
  }
  if (stat.isDirectory()) {
    const entries = fs.readdirSync(abs, { withFileTypes: true });
    for (const entry of entries) {
      const full = path.join(abs, entry.name);
      if (entry.isDirectory()) {
        collectFiles(full, ktFiles, xmlFiles);
      } else if (entry.isFile()) {
        if (entry.name.endsWith('.kt')) ktFiles.push(full);
        else if (entry.name.endsWith('.xml')) xmlFiles.push(full);
      }
    }
  }
}

function main() {
  const args = process.argv.slice(2);
  if (args.includes('-h') || args.includes('--help')) {
    console.log('Usage: node scripts/verify-ui-no-ai-copy.mjs [path ...]');
    process.exit(0);
  }

  const targets = args.length > 0 ? args : [DEFAULT_KT_DIR, DEFAULT_STRINGS_XML];
  const ktFiles = [];
  const xmlFiles = [];

  try {
    for (const target of targets) {
      collectFiles(target, ktFiles, xmlFiles);
    }
  } catch (err) {
    console.error(`FAIL: ${err.message}`);
    process.exit(1);
  }

  ktFiles.sort();
  xmlFiles.sort();

  if (ktFiles.length === 0 && xmlFiles.length === 0) {
    console.error('FAIL: No Kotlin (.kt) or strings XML (.xml) files found to scan.');
    process.exit(1);
  }

  const violations = [];

  for (const ktFile of ktFiles) {
    const content = fs.readFileSync(ktFile, 'utf8');
    scanKotlinSource(content, formatRelPath(ktFile), violations);
  }

  for (const xmlFile of xmlFiles) {
    const content = fs.readFileSync(xmlFile, 'utf8');
    scanStringsXml(content, formatRelPath(xmlFile), violations);
  }

  if (violations.length > 0) {
    console.error(`FAIL: ${violations.length} forbidden AI copy word(s) found:`);
    for (const v of violations) {
      console.error(`${v.file}:${v.line}:${v.match}`);
    }
    process.exit(1);
  }

  console.log('PASS: 0 forbidden AI copy words found.');
  process.exit(0);
}

main();
