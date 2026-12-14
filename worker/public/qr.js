/**
 * Self-contained ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level M).
 * Zero external dependencies / CDN-free for reliable offline and desktop companion rendering.
 * Supports Versions 1–14 (up to 362 UTF-8 bytes at EC Level M).
 */
(function (root) {
  'use strict';

  // GF(256) arithmetic with primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D)
  const GF_EXP = new Uint8Array(512);
  const GF_LOG = new Uint8Array(256);
  {
    let x = 1;
    for (let i = 0; i < 255; i++) {
      GF_EXP[i] = x;
      GF_LOG[x] = i;
      x <<= 1;
      if (x & 0x100) x ^= 0x11d;
    }
    for (let i = 255; i < 512; i++) {
      GF_EXP[i] = GF_EXP[i - 255];
    }
  }

  function gfMul(a, b) {
    if (a === 0 || b === 0) return 0;
    return GF_EXP[GF_LOG[a] + GF_LOG[b]];
  }

  function rsGeneratorPoly(degree) {
    let poly = [1];
    for (let i = 0; i < degree; i++) {
      const next = new Array(poly.length + 1).fill(0);
      const factor = GF_EXP[i];
      for (let j = 0; j < poly.length; j++) {
        next[j] ^= poly[j];
        next[j + 1] ^= gfMul(poly[j], factor);
      }
      poly = next;
    }
    return poly;
  }

  function rsComputeRemainder(data, ecCount) {
    const gen = rsGeneratorPoly(ecCount);
    const rem = new Uint8Array(ecCount);
    for (let i = 0; i < data.length; i++) {
      const factor = data[i] ^ rem[0];
      for (let j = 0; j < ecCount - 1; j++) {
        rem[j] = rem[j + 1];
      }
      rem[ecCount - 1] = 0;
      if (factor !== 0) {
        for (let j = 0; j < ecCount; j++) {
          rem[j] ^= gfMul(gen[j + 1], factor);
        }
      }
    }
    return rem;
  }

  // EC Level M specifications for Versions 1..14
  // [version, ecPerBlock, g1Blocks, g1DataCW, g2Blocks, g2DataCW, alignmentCoords]
  const VERSION_SPECS_M = [
    null,
    [1, 10, 1, 16, 0, 0, []],
    [2, 16, 1, 28, 0, 0, [6, 18]],
    [3, 26, 1, 44, 0, 0, [6, 22]],
    [4, 18, 2, 32, 0, 0, [6, 26]],
    [5, 24, 2, 43, 0, 0, [6, 30]],
    [6, 16, 4, 27, 0, 0, [6, 34]],
    [7, 18, 4, 31, 0, 0, [6, 22, 38]],
    [8, 22, 2, 38, 2, 39, [6, 24, 42]],
    [9, 22, 3, 36, 2, 37, [6, 26, 46]],
    [10, 26, 4, 43, 1, 44, [6, 28, 50]],
    [11, 30, 1, 50, 4, 51, [6, 30, 54]],
    [12, 22, 6, 36, 2, 37, [6, 32, 58]],
    [13, 22, 8, 37, 1, 38, [6, 34, 62]],
    [14, 24, 4, 40, 5, 41, [6, 26, 46, 66]],
  ];

  function utf8Encode(str) {
    if (typeof TextEncoder !== 'undefined') {
      return Array.from(new TextEncoder().encode(str));
    }
    const bytes = [];
    for (let i = 0; i < str.length; i++) {
      let c = str.charCodeAt(i);
      if (c < 0x80) {
        bytes.push(c);
      } else if (c < 0x800) {
        bytes.push(0xc0 | (c >> 6), 0x80 | (c & 0x3f));
      } else if (c >= 0xd800 && c <= 0xdbff && i + 1 < str.length) {
        const next = str.charCodeAt(++i);
        const cp = 0x10000 + (((c & 0x3ff) << 10) | (next & 0x3ff));
        bytes.push(
          0xf0 | (cp >> 18),
          0x80 | ((cp >> 12) & 0x3f),
          0x80 | ((cp >> 6) & 0x3f),
          0x80 | (cp & 0x3f)
        );
      } else {
        bytes.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 0x3f), 0x80 | (c & 0x3f));
      }
    }
    return bytes;
  }

  function selectVersion(byteLen) {
    for (let v = 1; v < VERSION_SPECS_M.length; v++) {
      const spec = VERSION_SPECS_M[v];
      const totalDataCW = spec[2] * spec[3] + spec[4] * spec[5];
      const countBits = v <= 9 ? 8 : 16;
      const requiredBits = 4 + countBits + byteLen * 8;
      if (requiredBits <= totalDataCW * 8) {
        return v;
      }
    }
    throw new Error('QR payload exceeds supported Version 14 EC-M capacity (362 bytes).');
  }

  function encodeDataCodewords(bytes, version) {
    const spec = VERSION_SPECS_M[version];
    const totalDataCW = spec[2] * spec[3] + spec[4] * spec[5];
    const totalDataBits = totalDataCW * 8;
    const countBits = version <= 9 ? 8 : 16;

    const bits = [];
    const pushBits = (val, len) => {
      for (let i = len - 1; i >= 0; i--) {
        bits.push((val >>> i) & 1);
      }
    };

    // Mode indicator: Byte mode = 0100
    pushBits(0b0100, 4);
    // Character count indicator
    pushBits(bytes.length, countBits);
    // Payload bytes
    for (let i = 0; i < bytes.length; i++) {
      pushBits(bytes[i], 8);
    }
    // Terminator (up to 4 zero bits)
    const termLen = Math.min(4, totalDataBits - bits.length);
    for (let i = 0; i < termLen; i++) bits.push(0);
    // Pad to byte boundary
    while (bits.length % 8 !== 0) bits.push(0);

    const codewords = [];
    for (let i = 0; i < bits.length; i += 8) {
      let cw = 0;
      for (let b = 0; b < 8; b++) cw = (cw << 1) | bits[i + b];
      codewords.push(cw);
    }

    // Pad codewords alternating 0xEC, 0x11
    const padBytes = [0xec, 0x11];
    let padIdx = 0;
    while (codewords.length < totalDataCW) {
      codewords.push(padBytes[padIdx & 1]);
      padIdx++;
    }
    return codewords;
  }

  function buildInterleavedStream(dataCodewords, version) {
    const [, ecPerBlock, g1Blocks, g1DataCW, g2Blocks, g2DataCW] = VERSION_SPECS_M[version];
    const dataBlocks = [];
    const ecBlocks = [];
    let offset = 0;

    for (let i = 0; i < g1Blocks; i++) {
      const block = dataCodewords.slice(offset, offset + g1DataCW);
      offset += g1DataCW;
      dataBlocks.push(block);
      ecBlocks.push(rsComputeRemainder(block, ecPerBlock));
    }
    for (let i = 0; i < g2Blocks; i++) {
      const block = dataCodewords.slice(offset, offset + g2DataCW);
      offset += g2DataCW;
      dataBlocks.push(block);
      ecBlocks.push(rsComputeRemainder(block, ecPerBlock));
    }

    const result = [];
    const maxDataLen = Math.max(g1DataCW, g2DataCW);
    for (let col = 0; col < maxDataLen; col++) {
      for (let b = 0; b < dataBlocks.length; b++) {
        if (col < dataBlocks[b].length) result.push(dataBlocks[b][col]);
      }
    }
    for (let col = 0; col < ecPerBlock; col++) {
      for (let b = 0; b < ecBlocks.length; b++) {
        result.push(ecBlocks[b][col]);
      }
    }
    return result;
  }

  function computeFormatBits(maskPattern) {
    // EC Level M format indicator is 0b00
    const data = (0b00 << 3) | (maskPattern & 0x7);
    let rem = data << 10;
    const gen = 0x537;
    for (let i = 14; i >= 10; i--) {
      if ((rem >>> i) & 1) {
        rem ^= gen << (i - 10);
      }
    }
    return ((data << 10) | rem) ^ 0x5412;
  }

  function computeVersionBits(version) {
    let rem = version << 12;
    const gen = 0x1f25;
    for (let i = 17; i >= 12; i--) {
      if ((rem >>> i) & 1) {
        rem ^= gen << (i - 12);
      }
    }
    return (version << 12) | rem;
  }

  function createBaseMatrix(version) {
    const size = 17 + 4 * version;
    const modules = Array.from({ length: size }, () => new Uint8Array(size));
    const isFunction = Array.from({ length: size }, () => new Uint8Array(size));

    const setFn = (r, c, dark) => {
      if (r < 0 || r >= size || c < 0 || c >= size) return;
      modules[r][c] = dark ? 1 : 0;
      isFunction[r][c] = 1;
    };

    // Finder patterns + 1-module white separators
    const drawFinder = (top, left) => {
      for (let dr = -1; dr <= 7; dr++) {
        for (let dc = -1; dc <= 7; dc++) {
          const r = top + dr;
          const c = left + dc;
          if (r < 0 || r >= size || c < 0 || c >= size) continue;
          const inOuter = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
          const onBorder = dr === 0 || dr === 6 || dc === 0 || dc === 6;
          const inCenter = dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4;
          setFn(r, c, inOuter && (onBorder || inCenter));
        }
      }
    };

    drawFinder(0, 0);
    drawFinder(0, size - 7);
    drawFinder(size - 7, 0);

    // Timing patterns
    for (let i = 8; i < size - 8; i++) {
      setFn(6, i, i % 2 === 0);
      setFn(i, 6, i % 2 === 0);
    }

    // Alignment patterns
    const coords = VERSION_SPECS_M[version][6];
    for (let i = 0; i < coords.length; i++) {
      for (let j = 0; j < coords.length; j++) {
        const cr = coords[i];
        const cc = coords[j];
        // Skip corners overlapping finder patterns
        const overlapsTopLeft = cr <= 8 && cc <= 8;
        const overlapsTopRight = cr <= 8 && cc >= size - 9;
        const overlapsBottomLeft = cr >= size - 9 && cc <= 8;
        if (overlapsTopLeft || overlapsTopRight || overlapsBottomLeft) continue;

        for (let dr = -2; dr <= 2; dr++) {
          for (let dc = -2; dc <= 2; dc++) {
            const dist = Math.max(Math.abs(dr), Math.abs(dc));
            setFn(cr + dr, cc + dc, dist === 0 || dist === 2);
          }
        }
      }
    }

    // Reserve format information areas (values written after masking)
    for (let i = 0; i <= 8; i++) {
      if (i !== 6) {
        setFn(8, i, false);
        setFn(i, 8, false);
      }
    }
    for (let i = 0; i < 8; i++) {
      setFn(8, size - 1 - i, false);
    }
    for (let i = 0; i < 7; i++) {
      setFn(size - 1 - i, 8, false);
    }
    // Fixed dark module
    setFn(size - 8, 8, true);

    // Version information (Versions 7+)
    if (version >= 7) {
      const verBits = computeVersionBits(version);
      for (let i = 0; i < 18; i++) {
        const dark = ((verBits >>> i) & 1) === 1;
        const a = Math.floor(i / 3);
        const b = size - 11 + (i % 3);
        setFn(a, b, dark);
        setFn(b, a, dark);
      }
    }

    return { size, modules, isFunction };
  }

  function placeDataBits(size, modules, isFunction, stream) {
    let bitIdx = 0;
    const totalBits = stream.length * 8;
    let upward = true;

    for (let rightCol = size - 1; rightCol >= 1; rightCol -= 2) {
      if (rightCol === 6) rightCol = 5; // Skip vertical timing column
      for (let step = 0; step < size; step++) {
        const r = upward ? size - 1 - step : step;
        for (let dx = 0; dx < 2; dx++) {
          const c = rightCol - dx;
          if (isFunction[r][c]) continue;
          let dark = 0;
          if (bitIdx < totalBits) {
            const cw = stream[bitIdx >>> 3];
            dark = (cw >>> (7 - (bitIdx & 7))) & 1;
            bitIdx++;
          }
          modules[r][c] = dark;
        }
      }
      upward = !upward;
    }
  }

  function writeFormatInfo(size, modules, maskPattern) {
    const bits = computeFormatBits(maskPattern);
    // Bit 0 is LSB, placed near top-right/bottom-left; Bit 14 is MSB at (8,0) & (size-1,8)
    for (let i = 0; i <= 5; i++) modules[8][i] = (bits >>> (14 - i)) & 1;
    modules[8][7] = (bits >>> 8) & 1;
    modules[8][8] = (bits >>> 7) & 1;
    modules[7][8] = (bits >>> 6) & 1;
    for (let i = 9; i < 15; i++) modules[14 - i][8] = (bits >>> (14 - i)) & 1;

    for (let i = 0; i < 8; i++) modules[8][size - 1 - i] = (bits >>> i) & 1;
    for (let i = 0; i < 7; i++) modules[size - 1 - i][8] = (bits >>> (14 - i)) & 1;
  }

  function maskCondition(mask, r, c) {
    switch (mask) {
      case 0: return (r + c) % 2 === 0;
      case 1: return r % 2 === 0;
      case 2: return c % 3 === 0;
      case 3: return (r + c) % 3 === 0;
      case 4: return (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0;
      case 5: return ((r * c) % 2) + ((r * c) % 3) === 0;
      case 6: return (((r * c) % 2) + ((r * c) % 3)) % 2 === 0;
      case 7: return (((r + c) % 2) + ((r * c) % 3)) % 2 === 0;
      default: return false;
    }
  }

  function evaluatePenalty(size, modules) {
    let penalty = 0;

    // Rule 1: 5+ consecutive same-color modules in row or column
    for (let r = 0; r < size; r++) {
      let runColor = modules[r][0];
      let runLen = 1;
      for (let c = 1; c < size; c++) {
        if (modules[r][c] === runColor) {
          runLen++;
        } else {
          if (runLen >= 5) penalty += 3 + (runLen - 5);
          runColor = modules[r][c];
          runLen = 1;
        }
      }
      if (runLen >= 5) penalty += 3 + (runLen - 5);
    }
    for (let c = 0; c < size; c++) {
      let runColor = modules[0][c];
      let runLen = 1;
      for (let r = 1; r < size; r++) {
        if (modules[r][c] === runColor) {
          runLen++;
        } else {
          if (runLen >= 5) penalty += 3 + (runLen - 5);
          runColor = modules[r][c];
          runLen = 1;
        }
      }
      if (runLen >= 5) penalty += 3 + (runLen - 5);
    }

    // Rule 2: 2x2 blocks of same color
    for (let r = 0; r < size - 1; r++) {
      for (let c = 0; c < size - 1; c++) {
        const v = modules[r][c];
        if (v === modules[r][c + 1] && v === modules[r + 1][c] && v === modules[r + 1][c + 1]) {
          penalty += 3;
        }
      }
    }

    // Rule 3: Finder-like 1:1:3:1:1 patterns with 4 light modules on either side
    const checkFinderLike = (arr) => {
      let hits = 0;
      for (let i = 0; i <= arr.length - 11; i++) {
        const p1 =
          arr[i] === 1 && arr[i + 1] === 0 && arr[i + 2] === 1 && arr[i + 3] === 1 &&
          arr[i + 4] === 1 && arr[i + 5] === 0 && arr[i + 6] === 1 &&
          arr[i + 7] === 0 && arr[i + 8] === 0 && arr[i + 9] === 0 && arr[i + 10] === 0;
        const p2 =
          arr[i] === 0 && arr[i + 1] === 0 && arr[i + 2] === 0 && arr[i + 3] === 0 &&
          arr[i + 4] === 1 && arr[i + 5] === 0 && arr[i + 6] === 1 && arr[i + 7] === 1 &&
          arr[i + 8] === 1 && arr[i + 9] === 0 && arr[i + 10] === 1;
        if (p1 || p2) hits++;
      }
      return hits * 40;
    };

    for (let r = 0; r < size; r++) {
      penalty += checkFinderLike(modules[r]);
    }
    const colBuf = new Uint8Array(size);
    for (let c = 0; c < size; c++) {
      for (let r = 0; r < size; r++) colBuf[r] = modules[r][c];
      penalty += checkFinderLike(colBuf);
    }

    // Rule 4: Dark/light balance
    let darkCount = 0;
    for (let r = 0; r < size; r++) {
      for (let c = 0; c < size; c++) {
        if (modules[r][c]) darkCount++;
      }
    }
    const percent = (darkCount * 100) / (size * size);
    const k = Math.floor(Math.abs(percent - 50) / 5);
    penalty += k * 10;

    return penalty;
  }

  function encodeQrMatrix(text) {
    const bytes = utf8Encode(String(text));
    const version = selectVersion(bytes.length);
    const dataCW = encodeDataCodewords(bytes, version);
    const stream = buildInterleavedStream(dataCW, version);
    const { size, modules, isFunction } = createBaseMatrix(version);
    placeDataBits(size, modules, isFunction, stream);

    let bestMask = 0;
    let bestPenalty = Infinity;
    let bestMatrix = null;

    for (let mask = 0; mask < 8; mask++) {
      const candidate = modules.map((row) => Uint8Array.from(row));
      for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
          if (!isFunction[r][c] && maskCondition(mask, r, c)) {
            candidate[r][c] ^= 1;
          }
        }
      }
      writeFormatInfo(size, candidate, mask);
      const score = evaluatePenalty(size, candidate);
      if (score < bestPenalty) {
        bestPenalty = score;
        bestMask = mask;
        bestMatrix = candidate;
      }
    }

    return {
      version,
      mask: bestMask,
      size,
      modules: bestMatrix,
    };
  }

  function renderQrSvg(text, options) {
    const opts = options || {};
    const margin = typeof opts.margin === 'number' ? opts.margin : 4;
    const dark = opts.dark || '#111827';
    const light = opts.light || '#FFFFFF';
    const label = opts.label || 'Gatolana proposal QR code';
    const qr = encodeQrMatrix(text);
    const viewSize = qr.size + margin * 2;

    const paths = [];
    for (let r = 0; r < qr.size; r++) {
      let c = 0;
      while (c < qr.size) {
        if (qr.modules[r][c]) {
          const start = c;
          while (c < qr.size && qr.modules[r][c]) c++;
          const runLen = c - start;
          paths.push(`M${start + margin},${r + margin}h${runLen}v1h-${runLen}z`);
        } else {
          c++;
        }
      }
    }

    const escapedLabel = String(label).replace(/[&<>"']/g, (ch) => {
      switch (ch) {
        case '&': return '&amp;';
        case '<': return '&lt;';
        case '>': return '&gt;';
        case '"': return '&quot;';
        default: return '&#39;';
      }
    });

    return [
      `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${viewSize} ${viewSize}" shape-rendering="crispEdges" role="img" aria-label="${escapedLabel}">`,
      `<rect width="${viewSize}" height="${viewSize}" fill="${light}"/>`,
      `<path d="${paths.join('')}" fill="${dark}"/>`,
      '</svg>',
    ].join('');
  }

  const api = {
    encodeQrMatrix,
    renderQrSvg,
  };

  if (typeof module !== 'undefined' && module.exports) {
    module.exports = api;
  } else {
    root.GatolanaQr = api;
  }
})(typeof globalThis !== 'undefined' ? globalThis : this);
