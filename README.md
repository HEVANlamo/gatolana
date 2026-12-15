# Gatolana (v2.1 — The Gate)

> *Inspect links, signatures, transaction impact, and wallet exposure before you sign.*

A **wallet-agnostic, native-first Solana review layer** (`app.gatolana.mobile`), built with **Pure Kotlin + Jetpack Compose (Material 3)** and paired with a **Cloudflare Workers (Hono TypeScript)** market-data & privacy guard proxy and **Desktop QR Web App**.

Gatolana v2.1 centers on **4 Core Pillars** with **CoinGecko market data at the decision center**:

1. **Link Review** — Checks domain risk and Solana token links locally first (`NORMAL`, `KNOWN DOMAIN`, `TOKEN LINK`, `SUSPICIOUS`, `BLOCKLISTED`) without interrupting ordinary websites (YouTube, news, social feeds).
2. **Signature Review** — Decodes `signMessage` and Sign-In With Solana (SIWS) payloads into readable fields, surfacing blind-signing risks and domain mismatches.
3. **Transaction Impact (CoinGecko Economic Impact + Fake Token Detection)** — Quantifies **Estimated value change** and **Balance exposed** in USD using CoinGecko prices and pool liquidity at signing time, and checks every token mint against an offline **Canonical Mint Registry** with zero-width/homoglyph normalization (`Token identity mismatch`: `Expected mint` vs `Received mint`).
4. **Wallet Exposure** — Scans SPL Token and Token-2022 accounts (`getTokenAccountsByOwner`) for active delegates and Token-2022 mint permissions (`PermanentDelegate`, `FreezeAuthority`, `TransferFeeConfig`, `TransferHook`), values exposed balances via CoinGecko, and builds clean SPL `Revoke` instructions routed through `TransactionReviewScreen` and MWA 2.0.

- **Native-First Web3 Browser:** 100% Native Kotlin/Compose chrome, decoders, analyzers, and review sheets; Android `WebView` is restricted strictly to rendering third-party web pages behind a single-method `@JavascriptInterface` bridge (`postMessage(requestJson)`) whose origin is read exclusively from `webView.url` on the Android main thread.
- **Hostname-Only Privacy Guard (`/v1/guard/*`):** Domain checks send **only bare hostnames** (`jup.ag`, `jupiter-rewards.example`). Full URLs containing `://`, paths `/`, or queries `?` are rejected with HTTP `400 PRIVACY_HOST_ONLY` and never logged.
- **Squads v4 Co-Signer (Secondary / Optional Mode):** Preserved for desktop-to-mobile 2-of-2 proposal verification and Per-Session Devnet Demo Vault sessions.
- **Brand Identity — The Gate:** Geometric 3-path **G** mark (`#2457E6` / `#1539A8` split at 45° with `#54C8FF` cyan tip on `#F5F7FB`), Android Adaptive + Monochrome icons, and a native Compose `Canvas` cold-launch overlay (automatically skipped on deep links, share intents, wallet returns, or reduced-motion settings).

### Strict Scope Lock

Gatolana intentionally excludes: EVM / MetaMask / Rabby support, Android `AccessibilityService`, AI chatbots, price-prediction ML, complex trading charts, and auto-sell automation.

---

## Architecture Overview

```text
                      GATOLANA v2.1 (Pure Kotlin + Compose)
        Native-first Solana review layer · MWA 2.0 wallet-agnostic
                                       │
         ┌─────────────────────────────┼─────────────────────────────┐
         │                             │                             │
   4 Core Review Pillars       Native-First Web3 Browser     Squads v4 Co-Signer
  Link · Signature · Impact     WebView (render-only) +       (Optional Secondary)
   Fake Token · Exposure        1-method JS Bridge +         Desktop QR Web App &
                                 Devnet demo_dapp.html       Devnet Demo Vault
         │                             │                             │
         └─────────────────────────────┼─────────────────────────────┘
                                       ▼
                     INDEPENDENT ON-DEVICE ANALYSIS & DECODING
      Wire (Legacy/v0 + ALT) · SPL / Token-2022 TLV · Squads v4 · SIWS / Message
      LocalDomainAnalyzer · FakeTokenDetector · EconomicImpact · WalletExposure
                                       │
                                       ▼
                        CLOUDFLARE WORKER PROXY (OPTIONAL)
        /v1/market/* (CoinGecko)  ·  /v1/guard/* (Hostname-Only, no full URLs)
                 /v1/review/*  ·  /v1/proposal/*  ·  /v1/demo/*
                                       │
                                       ▼
                                 USER DECISION
     Go back / Cancel  ·  Continue to website  ·  Approve via Any MWA 2.0 Wallet
                                       ▼
                            CONFIRMATION & HISTORY
                On-device activity log · Clear history · Explorer link
```

### Repository Structure

- [`app/`](app/) — Pure Kotlin + Jetpack Compose Android app (`app.gatolana.mobile`, `SunlitTheme`):
  - `browser/` — `SolanaProviderJs`, `BrowserFirewallBridge` (single `postMessage(requestJson)` method, origin strictly from `webView.url`, hardened WebView settings), `BrowserFirewallController`, `ProtectedBrowserScreen`, `BrowserFirewallSheets`.
  - `assets/demo_dapp.html` — Local Devnet demo dApp served via `WebViewAssetLoader` (`https://appassets.androidplatform.net/assets/demo_dapp.html`) supporting live harmless `0.0001 SOL` self-transfers through MWA 2.0.
  - `security/` — `TransactionEconomicImpactAnalyzer`, `FakeTokenDetector` (offline canonical mint registry + homoglyph normalization), `LocalDomainAnalyzer`, `MessageSafetyAnalyzer`, `AddressSafetyAnalyzer`, `WalletExposureScanner`, `DemoRiskFixtures` (`simulationOnly = true` non-executable risk demos).
  - `solana/wire/` — `CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder` + ALT resolution (skipping 56-byte ALT header).
  - `solana/token2022/` — `Token2022Inspector` decoding Mint (82B) + `AccountType` (byte 165) + TLV extensions.
  - `solana/squads/` — `MultisigAccountDecoder`, `ProposalAccountDecoder`, `VaultTransactionDecoder`, `VaultMessageDecoder`, and local vote builder/validator.
  - `solana/review/` — `InstructionResolver`, `AssetChangeAnalyzer`, `PermissionAnalyzer`, `TransactionReviewBuilder`, `ProposalReviewState`.
  - `wallet/` — `WalletRegistry` (generic `solana-wallet://` discovery), `SeekerWalletManager` (MWA 2.0 `connect`, `signMessage`, `signIn`, `signTransactions`, `signAndSendTransactions`, `Switch wallet`), `SplRevokeInstructionBuilder`, `IndependentVerificationGate`.
  - `data/` — `GateIntentParser`, `SolanaRpcClient` (Helius/RPC failover, `simulateTransaction`, `getTokenAccountsByOwner`), `ProxyApiClient`, `HistoryStore`, `Models`, `AppViewModel`.
  - `ui/` — `HomeScanScreen`, `DemoScenariosScreen`, `TokenResultSheet`, `TransactionReviewScreen`, `TechnicalDetailsScreen`, `ConfirmationHistoryScreen`, `WalletExposureCard`, `GatolanaLaunchOverlay`, `LaunchIntroPolicy`, `QrScannerView`, `ReviewCards`.
  - `GateActivity.kt` — Translucent review bottom-sheet activity (`launchMode="standard"`, `excludeFromRecents="true"`, `statusBarsPadding`, zero background services).
- [`worker/`](worker/) — Cloudflare Worker (Hono TypeScript):
  - `src/services/domainGuard.ts` — Privacy-first bare-hostname validator (`HTTP 400 PRIVACY_HOST_ONLY` for any URL/path/query) and honest 4-label classifier (`KNOWN_DOMAIN`, `UNKNOWN`, `SUSPICIOUS`, `BLOCKLISTED`).
  - `src/services/addressGuard.ts` — Canonical Solana mint registry, homoglyph normalization, known program checks, on-chain account classification, and CoinGecko pool liquidity/age enrichment.
  - `src/routes/guard.ts` — Mounted at `/v1/guard/*`: `GET/POST /v1/guard/domain`, `GET /v1/guard/address/:address`, `GET /v1/guard/token-identity/:mint`.
  - `src/services/rpcPool.ts` — `ResilientSolanaRpcPool` with Helius secret RPC support and immediate failover on HTTP `429`.
  - `src/services/marketDataProvider.ts` & `cache.ts` — CoinGecko / GeckoTerminal `MarketDataProvider` with edge caching and `/v1/market/resolve-pool`.
  - `src/routes/demo.ts`, `review.ts`, `wellKnown.ts` — Devnet Demo Vault, proposal/token review, SGT/SKR check, `/health`, `/.well-known/assetlinks.json`, `/privacy`, `/terms`.
  - `public/` — CDN-free **Desktop QR Web App** (`index.html`, `app.js`, `qr.js`, `styles.css`, `icon.svg`, `favicon.png`).
- [`branding/`](branding/) — "The Gate" vector master assets (`gatolana-symbol.svg`, `gatolana-wordmark.svg`, `gatolana-logo-light.svg`, `gatolana-logo-dark.svg`, `gatolana-icon-512.png`, `gatolana-icon-1024.png`, and `concepts/` size/mask sheets).
- [`test-vectors/`](test-vectors/) — Deterministic binary fixtures (`*.bin` + `*.expected.json` + `manifest.json`) verified byte-for-byte by Kotlin JUnit tests.
- [`.maestro/`](.maestro/) — 11 Maestro end-to-end UI regression flows (`01-launch.yaml` through `11-wallet-exposure.yaml`).
- [`qa/`](qa/) — Emulator QA evidence (`TEST_REPORT.md`, `WALLET_COMPATIBILITY.md`, `DEVNET_EVIDENCE.md`, `BUG_FIXES.md`, screenshots, screen recordings, logcat).
- [`scripts/`](scripts/) — [`generate-test-vectors.mjs`](scripts/generate-test-vectors.mjs), [`verify-apk-no-secrets.mjs`](scripts/verify-apk-no-secrets.mjs), and [`verify-ui-no-ai-copy.mjs`](scripts/verify-ui-no-ai-copy.mjs).

---

## Privacy-First Hostname-Only Guard (`/v1/guard/*`)

Gatolana prioritizes on-device local checks first. Whenever the Worker guard API is consulted, it enforces a strict **hostname-only privacy boundary**:

| Endpoint | Method | Input Contract | Behavior |
|---|---|---|---|
| `/v1/guard/domain` | `GET` (`?host=`) & `POST` (`{ "host": "..." }`) | Bare hostname only (e.g., `jup.ag`, `jupiter-rewards.example`) | Rejects any full URL (`://`), path (`/`), query (`?`), fragment (`#`), or `url` field with **HTTP `400 PRIVACY_HOST_ONLY`** without echoing or logging the rejected value. Returns one of 4 honest labels: `KNOWN_DOMAIN`, `UNKNOWN`, `SUSPICIOUS`, or `BLOCKLISTED` with explicit reason strings (e.g., `jupiter-rewards.example` -> *"This domain resembles jup.ag"*). |
| `/v1/guard/address/:address` | `GET` (`?cluster=mainnet-beta\|devnet`) | Base58 Solana public key | Classifies known Solana programs, canonical mints, Token-2022/SPL mints, wallets, and uninitialized accounts (explicitly noting that an uninitialized address is not automatically malicious), enriched with CoinGecko pool liquidity and pool age when applicable. |
| `/v1/guard/token-identity/:mint` | `GET` (`?symbol=&name=&cluster=`) | Base58 Solana mint address | Checks the mint against Gatolana's Canonical Mint Registry (with zero-width & Cyrillic/Greek homoglyph normalization), detects `MISMATCH` (`Expected mint` vs `Received mint`), and attaches CoinGecko pool liquidity/age and missing-price honesty. |

On Android, browsing history is stored strictly on-device with a **Save browsing history** toggle and one-tap **Clear history** button.

---

## Honest Compatibility Matrix

Gatolana separates **verified Android Emulator runs** from **pending external wallet / dApp live tests**.

### 1. MWA 2.0 Wallet Compatibility

Gatolana discovers installed `solana-wallet://` handlers generically via Android `PackageManager` (`WalletRegistry` + `SeekerWalletManager`) with zero wallet-vendor hardcoding, `Switch wallet` cache reset, and automatic `signTransactions` + RPC broadcast fallback.

| Wallet | Integration Path | Verification Status | Factual Evidence / Notes |
|---|---|---|---|
| **FakeWallet** (`com.solana.mobilewalletadapter.fakewallet`) | Standard MWA 2.0 (`solana-wallet://`) | **Verified on Emulator (`emulator-5554`, commit `049acf2`)** | Connected Devnet wallet `HVnLim...QVvhP`; signed & confirmed Squads v4 Proposal A **Reject** (`2Vo5kW...bzptCu`) and Proposal B **Approve & Execute** (`fQsZTb...HNunfb`) via Helius Devnet RPC. See [`qa/DEVNET_EVIDENCE.md`](qa/DEVNET_EVIDENCE.md). |
| **Phantom** | Standard MWA 2.0 + Digital Asset Links (`/.well-known/assetlinks.json`, `/favicon.png`) | **Pending live device test** | Not installed on local emulator; MWA registry, identity URI, and release certificate fingerprint matching verified via unit tests and `apksigner`. |
| **Solflare** | Standard MWA 2.0 (`solana-wallet://`) | **Pending live device test** | Supported via generic `solana-wallet://` discovery; awaiting interactive test on a device with Solflare installed. |
| **Backpack** | Standard MWA 2.0 (`solana-wallet://`) | **Pending live device test** | Supported via generic `solana-wallet://` discovery; awaiting interactive test on a device with Backpack installed. |
| **Seeker Seed Vault** | Standard MWA 2.0 / Seeker Connect (`solana-wallet://`) | **Pending physical Seeker test** | Requires physical Solana Seeker hardware; SGT/SKR inspection endpoints verified on Mainnet RPC. |
| **Other MWA 2.0 Wallets** | Generic `solana-wallet://` discovery | **Pending live device test** | Automatically discovered via `PackageManager`. |

### 2. Core Flows & Embedded Web3 Browser dApp Compatibility

| Flow / Target | Verification Status | Factual Evidence / Notes |
|---|---|---|
| **Home, Edge-to-Edge `WindowInsets`, Button Contrast, Responsive `320dp–411dp`** | **Verified on Emulator (`emulator-5554`)** | Confirmed in commits `3c1ab8f` and `049acf2`; screenshots in `qa/screenshots/after/`. |
| **Mainnet Token Review (CoinGecko Pro: SOL, USDC, JUP, BONK, PYUSD, Unlisted)** | **Verified on Emulator (`emulator-5554`)** | Verified live prices, Token-2022 `PermanentDelegate` on PYUSD, and `Reference price unavailable` on unlisted mints (`qa/DEVNET_EVIDENCE.md`). |
| **External Link Gate (`ACTION_VIEW` 6 domains, `ACTION_SEND`, `ACTION_PROCESS_TEXT`, `solana:`)** | **Verified on Emulator (`emulator-5554`)** | Verified via ADB intent dispatch (`qa/screenshots/before/09..17`). |
| **Squads v4 Devnet Demo Vault (Helius RPC, Proposal A Reject + Proposal B Approve & Execute)** | **Verified on Emulator (`emulator-5554`)** | 0 RPC failovers after Helius hotfix (`a49f821`); confirmed on Solana Devnet Explorer (`qa/DEVNET_EVIDENCE.md`). |
| **Worker `/v1/guard/*` Hostname-Only Guard & New Favicon** | **Verified via Vitest + Live Deploy (`e2ca7262-6ec6-49b4-9db0-01eae381a3ec`)** | `77` Worker Vitest tests passed; live `GET /health` (`200`), `/.well-known/assetlinks.json` (`200`), `/favicon.png` (`200`, `8,612` bytes), `/v1/guard/domain?host=jupiter-rewards.example` (`200 SUSPICIOUS`), `/v1/guard/domain?host=jup.ag` (`200 KNOWN_DOMAIN`), and `/v1/guard/domain?host=https://jup.ag/swap` (`400 PRIVACY_HOST_ONLY`). |
| **Embedded Browser — Local Devnet `demo_dapp.html` (`WebViewAssetLoader`)** | **Unit/bridge verified — pending Emulator interactive run** | Gate 1 bridge (`BrowserFirewallBridge`, `SolanaProviderJs`, `BrowserFirewallController`) and MWA `signMessage` wired in commit `5ecba3f`; live tap-through on `emulator-5554` pending v2.1 APK install. |
| **Embedded Browser — External dApps (`jup.ag`, `pump.fun`, `raydium.io`)** | **Pending live external dApp test** | Live third-party dApp compatibility in WebView depends on each dApp's injected Wallet Standard / `window.solana` expectations and has not yet been live-tested on `emulator-5554` / Seeker. |
| **6 Read-Only Risk Demos (`simulationOnly = true`) & Wallet Exposure Scanner** | **Unit-tested (`119` Android JUnit tests) — pending Emulator interactive run** | Non-executable demo fixtures are hard-locked away from MWA; live emulator walkthrough, launch video (`qa/recordings/gatolana-launch.mp4`), and `.maestro/10-browser-demo.yaml` & `.maestro/11-wallet-exposure.yaml` pending v2.1 APK install on `emulator-5554`. |
| **Physical Camera QR Decode & Release APK Digital Asset Links (`autoVerify`)** | **Pending physical device test** | Emulator virtual camera lacks a physical QR target; signed Release APK SHA-256 matches live `/.well-known/assetlinks.json`. |

---

## Read-Only Risk Demos & Harmless Devnet Signing

Every risk demo in Gatolana v2.1 sets `simulationOnly = true` in the controller and **never invokes `SeekerWalletManager` or MWA**:

| # | Demo Scenario | Fixture / Target | Calls MWA to Sign? |
|---|---|---|---|
| 1 | **Phishing domain** | Controlled RFC 2606 domain (`jupiter-rewards.example`) | No (read-only) |
| 2 | **Suspicious connection** | Internal demo page simulating `connect()` from a suspicious domain | No (read-only) |
| 3 | **Blind signature** | Sample hex/binary payload + mismatched SIWS domain for inspection | No (read-only) |
| 4 | **Unlimited approval (Hero Demo)** | Real SPL `Approve` USDC (`u64::MAX`) wire fixture decoded by `LegacyMessageDecoder` + `PermissionAnalyzer` + CoinGecko `Balance exposed` valuation | No (hard-blocked) |
| 5 | **Fake token / Address poisoning** | Counterfeit `USDC` mint mismatch (`Expected mint` vs `Received mint`) & lookalike prefix/suffix address fixture | No (read-only) |
| 6 | **Token-2022 risky permissions** | Sample mint (`PYUSD` / Devnet fixture) carrying `PermanentDelegate` & `FreezeAuthority` | No (read-only) |
| 7 | **Valid Devnet transaction** | Local `demo_dapp.html` (`https://appassets.androidplatform.net/assets/demo_dapp.html`) sending `0.0001 SOL` self-transfer on Devnet | **Yes** (real MWA 2.0 signature & confirmation) |

---

## Automatic Link Review & Android / MWA Boundaries

Gatolana's `GateActivity` declares scoped `ACTION_VIEW` HTTPS intent filters (zero `AccessibilityService`, zero background monitoring, zero screen-scraping overlays) for supported Solana token & explorer platforms (`pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com`, plus parser support for `gmgn.ai`, `raydium.io`, `rugcheck.xyz`, `explorer.solana.com`, `axiom.trade`, and `photon-sol.tinyastro.io`).

- **No silent popups on ordinary websites:** Standard sites (`NORMAL`) open normally without modal interruptions. `KNOWN DOMAIN` sites open normally and only display a Review Sheet when the site invokes `connect` or `sign*`.
- **Android 12+ `DomainVerificationManager` & Custom Tabs:** Android only auto-verifies domains that host Gatolana's own `/.well-known/assetlinks.json`. Users opt in to third-party token domains via **Link review → Open Android link settings** (`Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS`). When apps such as Telegram or X open links in Custom Tabs, use **Share → Inspect in Gatolana** (`ACTION_SEND`) or **Highlight text → Check with Gatolana** (`ACTION_PROCESS_TEXT`).
- **MWA boundary honesty:** Gatolana inspects flows routed through Gatolana (embedded Web3 browser, supported links, QR scans, share/text intents, `solana:` URIs, `gatolana://review-tx`, direct transfers, Wallet Exposure `Revoke`, and Squads v4 proposals). It **cannot** silently intercept direct signing sessions between an external third-party browser/dApp and Phantom, Solflare, or Backpack.

---

## How CoinGecko API Is Used

CoinGecko powers Gatolana's economic decision metrics without embedding any API key in the Android APK or Git repository:

1. **Transaction Economic Impact:** Values `Estimated value change`, `Balance exposed` (for `Approve` / `SetAuthority`), and pool liquidity impact (`sendUsd / poolLiquidityUsd`).
2. **Fake Token & Guard Enrichment:** Supplies reference price, largest pool liquidity, pool age, 24h volume, 24h trade count, and Top 10 holder share (Pro tier) across `/v1/market/*`, `/v1/review/token/:mint`, and `/v1/guard/token-identity/:mint`.
3. **Wallet Exposure Valuation:** Values exposed SPL / Token-2022 balances tied to active delegates or `PermanentDelegate` authorities.

### Data Honesty & Attribution Rules

- **Distinct Measurements (Never Collapsed):** Separates `Requested amount`, `Minimum received`, `Estimated value change`, `Balance exposed`, `CoinGecko reference`, and `Confirmed outcome`.
- **Missing Price Rule:** Missing CoinGecko prices are never coerced to `$0.00`. Gatolana keeps `referencePriceUsd = null` and displays **`Reference price unavailable — unable to estimate received value`**.
- **Not a Safety Endorsement:** Presence of a token on CoinGecko never implies safety.
- **Devnet vs. Mainnet Separation:** Devnet demo assets are tagged `Devnet demo asset` (`isDevnetDemoAsset = true`); Mainnet reference prices are tagged `marketReferenceCluster = "mainnet-beta"`.
- **Attribution:** All market responses and UI surfaces display **`Data provided by CoinGecko`** / **`Data by CoinGecko`** linking to [https://www.coingecko.com](https://www.coingecko.com).

---

## Phantom / Digital Asset Links & SGT Honesty

- **MWA `DappIdentity` (`SeekerWalletManager.kt`):** `name = "Gatolana"`, `uri = "https://gatolana-worker.hiehie3829.workers.dev"`, `icon = "/favicon.png"`.
- **Release Certificate SHA-256 (`/.well-known/assetlinks.json`):**
  `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`
- **SGT vs. Device & Hardware Signing Origin (`GET /v1/seeker/verify`):** Separates (1) on-chain Mainnet SGT ownership (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`), (2) active MWA connection, (3) client-reported Android device model (not RPC-verifiable), and (4) signing key hardware origin (neutral label: not verifiable via RPC without hardware attestation).
- **2-of-2 Demo vs. 2-of-3 Production Squads Multisig:** The Devnet Demo Vault uses 2-of-2 for clear two-device demonstration; production Mainnet funds should use a 2-of-3 setup with an offline recovery key.

---

## Build, Test & Verification Steps

### Prerequisites

- **JDK 17** (`JAVA_HOME`) & **Android SDK** (`ANDROID_HOME`, `compileSdk 37`, `minSdk 26`, `targetSdk 35`)
- **Node.js 22+** and **npm 10+**

### 1. Cloudflare Worker Typecheck & Unit Tests

```bash
cd worker
npm ci
npm run typecheck
npm test
```

### 2. Android Unit Tests & Debug APK

```bash
./gradlew testDebugUnitTest assembleDebug
```

### 3. UI Copy Audit (Zero Forbidden AI Marketing Words)

```bash
node scripts/verify-ui-no-ai-copy.mjs
```

Expected passing output: `PASS: 0 forbidden AI copy words found.`

### 4. Secret Scan (Repository + Built APKs)

```bash
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/debug
```

### 5. Signed ABI-Split Release APKs & Digital Asset Links Verification

```bash
GATOLANA_WORKER_BASE_URL="https://gatolana-worker.hiehie3829.workers.dev" \
RELEASE_STORE_FILE="/path/outside/repo/gatolana-release.jks" \
RELEASE_STORE_PASSWORD="<store-password>" \
RELEASE_KEY_ALIAS="<key-alias>" \
RELEASE_KEY_PASSWORD="<key-password>" \
./gradlew testDebugUnitTest assembleRelease

node scripts/verify-ui-no-ai-copy.mjs
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/release
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-arm64-v8a-release.apk
curl -fsSL https://gatolana-worker.hiehie3829.workers.dev/.well-known/assetlinks.json
```

### 6. Cloudflare Worker Deploy & Live Guard Smoke Check

```bash
cd worker
npx wrangler deploy

# Bare hostname check (expected HTTP 200 SUSPICIOUS -> "This domain resembles jup.ag")
curl -fsSL "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=jupiter-rewards.example"

# Full URL privacy rejection (expected HTTP 400 PRIVACY_HOST_ONLY)
curl -i "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=https://jup.ag/swap?ref=1"
```

### 7. Measured v2.1 Gate 3 Verification & Build Artifacts

- **Worker Tests:** `5` Vitest files, `77` tests passed (`npm run typecheck && npm test`).
- **Live Worker Deployment (`e2ca7262-6ec6-49b4-9db0-01eae381a3ec`):**
  - `GET https://gatolana-worker.hiehie3829.workers.dev/health` → HTTP `200` (`marketDataTier: "pro"`, `demoProposerConfigured: true`)
  - `GET https://gatolana-worker.hiehie3829.workers.dev/.well-known/assetlinks.json` → HTTP `200` (`4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`)
  - `GET https://gatolana-worker.hiehie3829.workers.dev/favicon.png` → HTTP `200` (`image/png`, `8,612` bytes, SHA-256 `f73048c85769317c2e8ca26fae878ee73ef6c9bceaeab286b0ff1a6fb21a3037`)
  - `GET https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=jupiter-rewards.example` → HTTP `200` (`SUSPICIOUS`, `resemblesDomain: "jup.ag"`)
  - `GET https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=jup.ag` → HTTP `200` (`KNOWN_DOMAIN`)
  - `GET https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=https://jup.ag/swap` → HTTP `400` (`PRIVACY_HOST_ONLY`)
- **Android Unit Tests (`v2.1.0`, `versionCode = 3`):** `18` JUnit test suites, `119` tests passed, `0` failed, `0` skipped.
- **Audits:** `PASS: 0 forbidden AI copy words found.` and `PASS: 0 secrets matched (scanned 181 repo files, 6 APK(s), 2796 APK entries).`
- **Release & Debug APKs (`/srv/workspace/reports/gatolana/`, all 3 Release APKs verified via `apksigner` SHA-256 `4ed3a19f25de2075fe517ae3720f4d15cdc0366b8df4d7ef16bf444368f46666`):**
  - `gatolana-arm64-release.apk`: `3,033,477` bytes · SHA-256 `9040ceae2e68c68808378cef00d2bb1fedd7f46b2817f48632d760ab4d3bfa4f`
  - `gatolana-x86_64-release.apk`: `3,049,948` bytes · SHA-256 `5b4e5165458baac7db23194de83c81025c187cdcf27b202e5acba9294cf6c03b`
  - `gatolana-universal-release.apk`: `3,263,711` bytes · SHA-256 `5c02c5329e1202d82dcf022a413fa9888de02de51c14a26b5cdde7571c80de4d`
  - `gatolana-arm64-debug.apk`: `23,160,025` bytes · SHA-256 `00fb3f10453806e2fe21d7cb4147dbd32279969b214853c4b4555ee56b7d039b`
  - `gatolana-x86_64-debug.apk`: `23,176,496` bytes · SHA-256 `331a2d75d3a8cf4ee83982b5f10ec433446bfd29b6abb3c73fa645c0d1eb1b86`
  - `gatolana-universal-debug.apk`: `23,390,259` bytes · SHA-256 `aa17e1443ccc7c134bbbacf2e5bd0c4659f7cb6f44181a9c529c0d6027f767c4`

### 8. Maestro UI Regression Suite (`.maestro/`) & Remaining Manual `emulator-5554` QA

11 flows covering launch, wallet connect, token review, QR result, share intent, Squads demo session, proposal review, history, error recovery, embedded browser demo (`.maestro/10-browser-demo.yaml`), and wallet exposure (`.maestro/11-wallet-exposure.yaml`):

```bash
maestro test .maestro/
```

Remaining manual QA steps on Windows `emulator-5554` / physical Seeker after downloading the v2.1 APKs:
1. Install `gatolana-x86_64-debug.apk` (or release universal/arm64) on `emulator-5554` and record the cold-launch "The Gate" Compose animation to `qa/recordings/gatolana-launch.mp4` (`0.1s..1.8s` frames) plus verify `LaunchIntroPolicy` skips animation on `ACTION_VIEW` / `ACTION_SEND` / `ACTION_PROCESS_TEXT` / wallet returns.
2. Run live interactive tap-through on `demo_dapp.html` (`0.0001 SOL` Devnet self-transfer via FakeWallet/MWA), all 6 `simulationOnly = true` Demo Scenarios, and live Wallet Exposure scan + SPL `Revoke` flow.
3. Live-test external Web3 dApps (`jup.ag`, `pump.fun`, `raydium.io`) inside the embedded browser and update the Compatibility Matrix with real observed behavior.
