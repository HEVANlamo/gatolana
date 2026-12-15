# Gatolana (v2.2.0 — Consumer Production Release)

> *Inspect links, tokens, signatures, transaction impact, and wallet exposure before you sign.*

**Gatolana** (`app.gatolana.mobile`, `v2.2.0`, `versionCode = 4`) is a **Browser-first, wallet-agnostic Solana review layer for Android and Solana Seeker**, built with **Pure Kotlin + Jetpack Compose (Material 3)** and backed by an optional **Cloudflare Workers (Hono TypeScript)** market-data and hostname-only guard proxy.

---

## What Changed in v2.2.0 (Consumer Production Release)

1. **Browser-First Consumer Home (`Browser` | `Scan` | `History` | `Wallet` + `Settings`):**
   - Opens directly to the clean consumer **Browser** home (search/URL bar, `Jupiter`, `Pump.fun`, `Raydium` shortcuts, local `Recent` list, and an optional dismissible `Set as default browser` strip when `ROLE_BROWSER` is not yet held).
   - Removes hackathon demo banners (`Try demo ->`, top-right `Demos` pill, and `Demo dApp` shortcut) from the production Home surface; Devnet testing lives cleanly under **Settings -> Devnet test mode** (and **Developer Tools -> Test Scenarios** in debug builds).
   - Preserves **"The Gate"** brand identity (`#2457E6` / `#1539A8` / `#54C8FF`), `GatolanaLaunchOverlay` cold-launch animation (`LaunchIntroPolicy` skips on external links, QR intents, wallet returns, and reduced motion), edge-to-edge `WindowInsets.safeDrawing`, `64.dp` bottom bar, and high-contrast buttons.
2. **Android Default Browser (`ROLE_BROWSER`) & Opt-In External Link Firewall:**
   - Declares generic `http`/`https` browser intent filters on `BrowserRouterActivity`, `CATEGORY_APP_BROWSER` on `MainActivity`, and a minimal honest `CustomTabsService` (`GatolanaCustomTabsService` via `androidx.browser:browser`).
   - **Option A Regular Website Default (User-Selectable in Settings):**
     - **Open in external browser (Default):** Regular non-suspicious websites (`NORMAL` / `UNKNOWN`) hand off quietly to the user's chosen external browser (queried dynamically excluding `app.gatolana.mobile` with an anti-loop guard) with zero popup.
     - **Open inside Gatolana (Opt-in in Settings):** Loads regular websites cleanly inside Gatolana's WebView with zero warning prompt.
   - **Suspicious, Blocklisted & Token Links:** `BLOCKLISTED`, `SUSPICIOUS`, `TOKEN_LINK`, `POOL_LINK`, `SOLANA_PAY`, `SQUADS_PROPOSAL`, and `RAW_TX` links open directly in `GateActivity`'s translucent review sheet over the calling app.
3. **Unified URL Classification (`UnifiedUrlRouter`) & Pre-Navigation + SPA Token Popup (12 Platforms):**
   - Single classification engine shared across `BrowserRouterActivity`, `GateActivity`, `ProtectedBrowserScreen`, `AppViewModel`, QR scanner, `ACTION_SEND`, and `ACTION_PROCESS_TEXT`.
   - Strict precedence invariant: `BLOCKLISTED > SUSPICIOUS > TOKEN_LINK / POOL_LINK > KNOWN_DOMAIN > NORMAL / UNKNOWN`.
   - Intercepts token links **before WebView load** and across **Next.js / SPA client-side navigation** (`pump.fun`, `solscan.io`, and 10 more platforms) with an exact-once `Continue to website` guard and anti-duplicate-popup deduplication.
   - **Complete 12-Platform Token & Account Coverage:**
     - **`pump.fun` / `www.pump.fun`:** `/coin/<MINT>`, `/<prefix>/coin/<MINT>`, and root `/<MINT>` (only valid 32-byte Base58 pubkeys; ordinary routes like `/`, `/board`, `/profile`, `/create` remain `KNOWN_DOMAIN`).
     - **`solscan.io` / `www.solscan.io`:** `/token/<MINT>` (preserving `?cluster=devnet` / `mainnet-beta`) and account-type-aware `/account/<ADDRESS>` (verifies on-chain owner `Tokenkeg...` / `TokenzQd...` before labeling as a token mint, so wallet/program accounts are honestly shown as non-mint accounts).
     - **10 Additional Platforms:** `dexscreener.com`, `jup.ag` (`/tokens/`, `/swap/`), `birdeye.so`, `geckoterminal.com` (`/tokens/`, `/pools/`), `gmgn.ai` (`/sol/token/`, `/solana/token/`), `raydium.io`, `rugcheck.xyz`, `explorer.solana.com` (`/token/`, `/address/`), `axiom.trade`, and `photon-sol.tinyastro.io`.
4. **Immediate QR Scan Results:**
   - Stops and closes the CameraX preview on the first decoded frame and opens the expanded `TokenResultSheet`, `TransactionReviewScreen`, or `SuspiciousWebsiteSheet` immediately with loading placeholders—no scrolling required to view the primary result.
5. **Seeker Integration — SKR Exposure & 4-State SGT Verification:**
   - **SKR (Official Mint `SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals):** Displays actual SKR balance, CoinGecko USD reference value, active delegates, delegated exposure (`min(delegatedAmount, balance) * usdPrice`), SPL `Revoke` review flow, counterfeit `SKR` mint mismatch alerts, and multi-signal Seeker/SKR claim/airdrop phishing detection (e.g., `seeker-claim-airdrop.example`, never triggered on a single word alone) aligned between Android `LocalDomainAnalyzer` and Worker `/v1/guard/domain`.
   - **Seeker Genesis Token (Official Group `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`):** Shows 4 honest states in the **Wallet** tab—`Verified`, `No SGT found`, `Unable to verify`, and `Mainnet data unavailable`—with neutral `Hardware origin: Not verifiable via RPC`. Core features are never gated behind SGT or SKR ownership.

---

## Strict Privacy & Scope Guarantees

### Privacy Locks (Non-Negotiable)

- **ZERO `AccessibilityService`:** Gatolana never requests or registers an Android Accessibility Service.
- **ZERO `SYSTEM_ALERT_WINDOW` / Screen Scraping:** No floating overlay windows over other apps, no screen capture, and no background clipboard reading.
- **User-Initiated Only:** Reviews trigger strictly on explicit user actions (tapping a link routed to Gatolana, scanning a QR code, sharing via `ACTION_SEND`, highlighting text via `ACTION_PROCESS_TEXT`, or interacting with a dApp inside Gatolana Browser).
- **Local-First Analysis & Hostname-Only Guard (`/v1/guard/*`):** Domain checks run locally first. When Worker `/v1/guard/domain` is consulted, it accepts **only bare hostnames** (e.g., `jup.ag`, `www.solscan.io`, `seeker-claim-airdrop.example`). Any full URL (`://`), path (`/`), query (`?`), fragment (`#`), userinfo (`@`), or encoded delimiter is rejected with **HTTP `400 PRIVACY_HOST_ONLY`** without echoing or logging the rejected input.
- **On-Device History Control:** Browsing and confirmation history stay strictly on-device with a **Save browsing history** toggle and one-tap **Clear history** action in **Settings**. Auth and private URLs are never persisted remotely.

### Strict Scope Lock

Gatolana intentionally excludes: EVM / MetaMask / Rabby support, `AccessibilityService`, `SYSTEM_ALERT_WINDOW`, background clipboard/screen scraping, auto-sell automation, price-prediction ML, and AI chatbots.

---

## Architecture Overview

```text
                  GATOLANA v2.2.0 (Pure Kotlin + Jetpack Compose)
     Browser-First Consumer Release · ROLE_BROWSER · MWA 2.0 Wallet-Agnostic
                                        │
        ┌───────────────────────────────┼───────────────────────────────┐
        │                               │                               │
 BrowserRouterActivity           ProtectedBrowserScreen         Scan · History · Wallet
 ROLE_BROWSER + CustomTabs       Render-only WebView +          Immediate QR Sheet ·
 Option A external handoff       1-method JS bridge +           SKR Exposure · 4-State SGT
 vs. Inside Gatolana             Pre-Nav & SPA Token Sheet      Optional Squads Co-Signer
        │                               │                               │
        └───────────────────────────────┴───────────────────────────────┘
                                        ▼
                      UNIFIED ON-DEVICE CLASSIFICATION & DECODING
          UnifiedUrlRouter (LocalDomainAnalyzer + GateIntentParser, 12 platforms)
          Wire (Legacy/v0 + ALT) · SPL / Token-2022 TLV · Squads v4 · SIWS / Message
          FakeTokenDetector · TransactionEconomicImpactAnalyzer · WalletExposureScanner
                                        │
                                        ▼
                     OPTIONAL CLOUDFLARE WORKER PROXY (HONO TS)
       /v1/guard/* (Hostname-Only, 400 PRIVACY_HOST_ONLY) · /v1/market/* (CoinGecko)
           /v1/review/* · /v1/seeker/verify · /v1/proposal/* · /v1/demo/*
                                        │
                                        ▼
                                  USER DECISION
      Go back / Reject · Continue to website · Approve via Any MWA 2.0 Wallet
```

### Persistent Project Documentation

- [`PROJECT_CONTEXT.md`](PROJECT_CONTEXT.md) — Current system architecture, release metadata, and toolchain facts
- [`CURRENT_TASKS.md`](CURRENT_TASKS.md) — Stage 1/2 completion status and Windows `emulator-5554` `TEST 01..18` checklist
- [`KNOWN_BUGS.md`](KNOWN_BUGS.md) — Verified limitations, platform boundaries, and open QA items
- [`DECISIONS.md`](DECISIONS.md) — Architectural Decision Records (Option A external handoff, `UnifiedUrlRouter`, `/account/` mint check, P2 SGT deferral)
- [`CHANGELOG.md`](CHANGELOG.md) — Release history from v2.0 through v2.2.0 (`versionCode = 4`)

---

## Privacy-First Hostname-Only Guard (`/v1/guard/*`)

| Endpoint | Method | Input Contract | Behavior |
|---|---|---|---|
| `/v1/guard/domain` | `GET` (`?host=`) & `POST` (`{ "host": "..." }`) | Bare hostname only (case-folded with `www.` normalization, e.g., `jup.ag`, `WWW.SOLSCAN.IO`, `seeker-claim-airdrop.example`) | Rejects any full URL (`://`), path (`/`), query (`?`), fragment (`#`), or `url` parameter with **HTTP `400 PRIVACY_HOST_ONLY`** without echoing or logging the input. Returns 4 honest labels: `KNOWN_DOMAIN`, `UNKNOWN`, `SUSPICIOUS`, or `BLOCKLISTED`. Multi-signal Seeker/SKR + claim/airdrop lures return `SUSPICIOUS` (`resemblesDomain: "solanamobile.com"`), while single-word benign hosts (e.g., `job-seeker.example`, `airdrop-guide.example`) remain `UNKNOWN`. |
| `/v1/guard/address/:address` | `GET` (`?cluster=mainnet-beta\|devnet`) | Base58 Solana public key | Classifies known Solana programs, canonical mints, SPL/Token-2022 mints, wallets, and uninitialized accounts (explicitly noting uninitialized != malicious), with CoinGecko liquidity and pool age enrichment. |
| `/v1/guard/token-identity/:mint` | `GET` (`?symbol=&name=&cluster=`) | Base58 Solana mint address | Checks canonical mint registry (including zero-width and Cyrillic/Greek homoglyph normalization), flags `MISMATCH` (`Expected mint` vs `Received mint`), and preserves `null` missing prices. |
| `/v1/seeker/verify` | `GET` (`?wallet=<Base58>&mwaConnected=true\|false`) | Base58 Solana wallet address | Verifies Mainnet Token-2022 SGT membership in `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te` and reads best-effort SKR balance (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`). Returns honest non-RPC-verifiable hardware/device labels. |

---

## Custom Tabs & Android Platform Support Boundary

Android controls how third-party apps open links:

- **Default Browser (`ROLE_BROWSER`) + Custom Tabs (`CustomTabsService`):** Gatolana declares standard `http`/`https` `ACTION_VIEW` filters, `CATEGORY_APP_BROWSER`, and an honest minimal `GatolanaCustomTabsService` (advertising only actually implemented callbacks—no fabricated warmup/prefetch/side-sheet capabilities).
- **Regular Website Handoff (`Option A` vs `Inside Gatolana`):** By default, non-suspicious regular websites hand off silently to the user's preferred external browser (discovered dynamically excluding `app.gatolana.mobile`). Users who prefer browsing inside Gatolana can switch to **Open inside Gatolana** in **Settings**.
- **Third-Party Closed In-App Browsers:** Some apps (for example, Telegram, X, Discord, or Gmail when an internal webview or pinned Chrome Custom Tab is forced) open links inside their own closed in-app browser instead of invoking Android's default browser. Gatolana never uses `AccessibilityService` or overlay scraping to force interception inside those apps; instead, users can tap **Open in browser**, use **Share -> Inspect in Gatolana** (`ACTION_SEND`), or **Highlight text -> Check with Gatolana** (`ACTION_PROCESS_TEXT`).
- **MWA Signing Boundary:** Gatolana reviews flows routed through Gatolana (Gatolana Browser, intercepted links, QR scans, share/text intents, `solana:` URIs, `gatolana://review-tx`, Wallet Exposure `Revoke`, and optional Squads v4 proposals). It cannot silently intercept direct signing sessions between an external browser/dApp and Phantom, Solflare, or Backpack.

---

## Honest Compatibility Matrices

Gatolana strictly separates **verified historical builds / unit tests** from **Windows `emulator-5554` live GUI QA** (`PENDING_DEVICE_QA` until executed on device).

### 1. Browser & Link Interception Compatibility Matrix (`v2.2.0`)

| Source App / Link Flow | Routing Mechanism | v2.2.0 Live Device Status | Honest Notes / Boundaries |
|---|---|---|---|
| **Gmail — "Open web links in Gmail" OFF** | `ROLE_BROWSER` -> `BrowserRouterActivity` (`ACTION_VIEW`) | `PENDING_DEVICE_QA` (`emulator-5554`) | Expected to route directly through `BrowserRouterActivity` once Gatolana holds `ROLE_BROWSER`. |
| **Gmail — "Open web links in Gmail" ON** | Android Custom Tabs (`CustomTabsService` + `EXTRA_SESSION`) | `PENDING_DEVICE_QA` (`emulator-5554`) | Depends on whether Gmail binds the `ROLE_BROWSER` `CustomTabsService` or pins Chrome; empirical check required on `emulator-5554`. |
| **Telegram** | In-app browser (default) or external browser (`ROLE_BROWSER`) | `PENDING_DEVICE_QA` (`emulator-5554`) | When Telegram's in-app browser is enabled, users tap **Open in browser** or **Share -> Gatolana**. |
| **X (Twitter)** | In-app Custom Tab / WebView or external browser | `PENDING_DEVICE_QA` (`emulator-5554`) | Depends on X's Custom Tabs provider binding; fallback via **Open in browser** or **Share -> Gatolana**. |
| **Discord** | In-app Custom Tab / WebView or external browser | `PENDING_DEVICE_QA` (`emulator-5554`) | Depends on Discord's browser setting; fallback via **Open in browser** or **Share -> Gatolana**. |
| **Generic `ACTION_VIEW` (`https://` phishing, token, Web2)** | `BrowserRouterActivity` + `UnifiedUrlRouter` | `PENDING_DEVICE_QA` (`emulator-5554`) | Prior v2.1 scoped 6-domain `ACTION_VIEW` was verified on `emulator-5554`; v2.2.0 generic `ROLE_BROWSER` + Option A external handoff awaits live emulator QA (`TEST 01..18`). |
| **Share Sheet (`ACTION_SEND`) & Text Selection (`ACTION_PROCESS_TEXT`)** | `GateActivity` + `UnifiedUrlRouter` | `PENDING_DEVICE_QA` (`emulator-5554`) | Verified on v2.1 (`qa/screenshots/before/09..17`); re-verification under v2.2.0 `UnifiedUrlRouter` pending on emulator. |
| **Gatolana Browser (`ProtectedBrowserScreen`) — `pump.fun` / `solscan.io` Pre-Nav & SPA** | `shouldOverrideUrlLoading` + injected navigation observer + `doUpdateVisitedHistory` fallback | `PENDING_DEVICE_QA` (`emulator-5554`) | Live Next.js SPA tap-through (`Go back` vs exact-once `Continue to website`) and Solscan `/account/` mint vs wallet test pending on emulator. |

### 2. MWA 2.0 Wallet Compatibility Matrix

Gatolana discovers installed `solana-wallet://` handlers generically via Android `PackageManager` (`WalletRegistry` + `SeekerWalletManager`) with zero wallet-vendor hardcoding, `Switch wallet` session reset, and automatic `signTransactions` + RPC broadcast fallback.

| Wallet | Integration Path | Verification Status | Factual Evidence / Notes |
|---|---|---|---|
| **FakeWallet** (`com.solana.mobilewalletadapter.fakewallet`) | Standard MWA 2.0 (`solana-wallet://`) | **v2.1 Verified on `emulator-5554` (`049acf2`); v2.2.0 `PENDING_DEVICE_QA`** | Confirmed Devnet connection (`HVnLim...QVvhP`) and signed Squads v4 Reject (`2Vo5kW...bzptCu`) + Approve & Execute (`fQsZTb...HNunfb`) via Helius RPC (`qa/DEVNET_EVIDENCE.md`). v2.2.0 Wallet tab, SKR exposure, and SPL Revoke re-test pending on emulator. |
| **Phantom** (`app.phantom`) | Standard MWA 2.0 + Digital Asset Links (`/.well-known/assetlinks.json`, `/favicon.png`) | `PENDING_DEVICE_QA` (`emulator-5554` / device) | Installed on Windows `emulator-5554` test target; Digital Asset Links release SHA-256 fingerprint verified via `apksigner` and live Worker endpoint. |
| **Solflare** | Standard MWA 2.0 (`solana-wallet://`) | `PENDING_DEVICE_QA` (device) | Discovered generically via `solana-wallet://`; awaiting interactive test on a device with Solflare installed. |
| **Backpack** | Standard MWA 2.0 (`solana-wallet://`) | `PENDING_DEVICE_QA` (device) | Discovered generically via `solana-wallet://`; awaiting interactive test on a device with Backpack installed. |
| **Seeker Seed Vault** | Standard MWA 2.0 / Seeker Connect (`solana-wallet://`) | **Pending physical Seeker hardware** | Requires physical Solana Seeker hardware; Mainnet SGT/SKR Worker endpoint (`/v1/seeker/verify`) verified via Vitest and live deploy. |

---

## How CoinGecko API Is Used (Data Honesty & Attribution)

- **Economic Impact & Exposure:** Powers `Estimated value change`, `Balance exposed` (including official SKR `min(delegatedAmount, balance) * usdPrice`), pool liquidity, pool age, 24h volume, and Top 10 holder share without embedding any API key in the APK or repository.
- **Missing Price Rule:** Missing prices stay `null` and display **`Reference price unavailable`**—never coerced to `$0.00`.
- **Not a Safety Endorsement:** CoinGecko listing never implies a token is safe.
- **Attribution:** All market surfaces show **`Data provided by CoinGecko`** / **`Data by CoinGecko`** linking to [https://www.coingecko.com](https://www.coingecko.com).

---

## Research / Post-P1 (Not Shipped in v2.2.0): Optional SGT Community Reports (P2)

> **Status:** `Research / Post-P1 (Not shipped in v2.2.0)` — design-only specification. Gatolana v2.2.0 intentionally ships **zero** unvalidated public crowdsourced reporting endpoints or UI submissions.

### Design Scope & Deferral Rationale

- **Goal (Future Post-P1):** Allow verified Seeker Genesis Token (SGT) holders to submit structured phishing domain or counterfeit-mint reports backed by a signed Solana message (`signMessage`) proving wallet control + on-chain Mainnet SGT group membership (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`).
- **Why Deferred Beyond v2.2.0:**
  1. **Abuse & False-Positive Risk:** Unmoderated public reports can be weaponized to grief legitimate Solana dApps or flood blocklists.
  2. **Verification & Quorum Requirements:** Safe production rollout requires deterministic quorum thresholds, per-SGT rate limits, cryptographic signature replay prevention (nonce + domain-bound SIWS payload), appeals/triage tooling, and clear separation between unverified community flags and curated blocklist entries.
  3. **Privacy Alignment:** Any future report submission must remain strictly opt-in, transmit only the explicitly reported bare hostname or mint address, and never auto-upload browsing telemetry.

---

## dApp Store Readiness Checklist (`v2.2.0`, `versionCode = 4`)

| Requirement | Status | Reference / Verification |
|---|---|---|
| `dapp-store/config.yaml` updated to `version: "2.2.0"` (`versionCode = 4`), zero banned AI words | **Ready** | [`dapp-store/config.yaml`](dapp-store/config.yaml) |
| App icon (`512x512` PNG, "The Gate" mark) | **Ready** | [`dapp-store/assets/icon-512.png`](dapp-store/assets/icon-512.png) (`14,149` bytes) |
| Privacy Policy, Terms & Support URLs live on Worker | **Ready** | `https://gatolana-worker.hiehie3829.workers.dev/privacy` & `/terms` |
| Digital Asset Links (`/.well-known/assetlinks.json`) matching release keystore SHA-256 | **Ready** | `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66` |
| Worker TypeScript typecheck & Vitest suite (`domainGuard` Seeker/SKR + `www.` alignment) | **Verified (`5` files, `79` tests passed)** | `cd worker && npm run typecheck && npm test` |
| UI copy audit (`0` banned AI words) & secret scan (`0` secrets matched) | **Verified in Stage 2 VPS Gate** | `node scripts/verify-ui-no-ai-copy.mjs` & `verify-apk-no-secrets.mjs` |
| Signed Release `arm64-v8a` / `x86_64` / `universal` APKs (`v2.2.0`, `versionCode = 4`) + merged manifest check | **Built & verified in Stage 2 VPS Gate** | Archived to `/srv/workspace/reports/gatolana/` with `apksigner verify` & `SHA256SUMS.txt` |
| 4 real consumer screenshots (`01-browser-home.png`..`04-wallet-exposure.png`) & `banner-1200x600.png` | `PENDING_DEVICE_QA` | Capture on Windows `emulator-5554` / Seeker after downloading verified v2.2.0 APKs (no fabricated screenshots) |
| Interactive Windows `emulator-5554` QA (`TEST 01..18`) | `PENDING_DEVICE_QA` | Tracked in [`CURRENT_TASKS.md`](CURRENT_TASKS.md) |
| `dapp-store validate` / `create release` submission | **Held (Do NOT submit before device QA & real screenshots)** | Run manually after `PENDING_DEVICE_QA` completes |

---

## Build, Test & Verification Commands

### Prerequisites

- **JDK 17** (`JAVA_HOME`) & **Android SDK** (`ANDROID_HOME`, `minSdk 26`, `targetSdk 35`)
- **Node.js 22+** and **npm 10+**

### 1. Cloudflare Worker Typecheck & Tests

```bash
cd worker
npm ci
npm run typecheck
npm test
```

Latest measured result on v2.2.0: `5` test files, `79` tests passed (`0` failed), including multi-signal Seeker/SKR lure classification (`seeker-claim-airdrop.example` -> `SUSPICIOUS`, single-word `job-seeker.example` / `airdrop-guide.example` -> `UNKNOWN`), `www.` normalization, `drainer-demo.example` blocklist parity, and `400 PRIVACY_HOST_ONLY` enforcement.

### 2. UI Copy Audit & Secret Scan

```bash
node scripts/verify-ui-no-ai-copy.mjs
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/release
```

### 3. Unified Android Test, Lint, Debug & Signed Release Build

```bash
# Source release signing env outside Git before running assembleRelease
./gradlew --no-daemon --no-configuration-cache \
  testDebugUnitTest lintDebug assembleDebug assembleRelease --stacktrace

$ANDROID_HOME/build-tools/35.0.0/apksigner verify --verbose --print-certs \
  app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

### 4. Live Worker Guard Smoke Check

```bash
# Bare hostname multi-signal Seeker lure (expected HTTP 200 SUSPICIOUS)
curl -fsSL "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=seeker-claim-airdrop.example"

# Bare hostname WWW normalization (expected HTTP 200 KNOWN_DOMAIN)
curl -fsSL "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=WWW.SOLSCAN.IO"

# Full URL privacy rejection (expected HTTP 400 PRIVACY_HOST_ONLY)
curl -i "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=https://jup.ag/swap?ref=1"
```
