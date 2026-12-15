# Gatolana

> *Your laptop proposes. Your Seeker verifies. You decide.*

A **wallet-agnostic Solana transaction & token review layer** (`app.gatolana.mobile`), built with **Pure Kotlin + Jetpack Compose (Material 3)** and paired with a **Cloudflare Workers (Hono TypeScript)** market-data proxy and **Desktop QR Web App**.

- **Primary Experience — Mobile Gate:** Bottom-sheet token & pre-sign review when opening supported token links (`pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com` when routed by Android), scanning QR codes, highlighting addresses (`ACTION_PROCESS_TEXT`), sharing links (`ACTION_SEND`), or preparing transactions (`solana:` URIs, direct SOL/SPL/Token-2022 transfers, `gatolana://review-tx`) — **no wallet connection or Squads multisig required to inspect tokens**.
- **Optional Mode — Squads v4 Co-Signer:** Independent desktop-to-mobile 2-of-2 proposal verification and voting with a Per-Session Devnet Demo Vault for reviewers.
- **Universal MWA 2.0 Support:** Discovers installed `solana-wallet://` handlers generically via Android `PackageManager` with `Switch wallet` support and zero vendor hardcoding.

---

## Architecture Overview

```text
                        GATOLANA (Pure Kotlin / Android)
         Wallet-agnostic Solana token & transaction review before signing
                                       │
                  ┌────────────────────┴────────────────────┐
                  │                                         │
             Mobile Gate (Primary)                Squads v4 Co-Signer (Optional)
    Token Links (6 domains) · QR · Share/Text      Desktop QR Web App (ID-only QR)
     solana: URI · Direct Transfer · review-tx     Per-Session Devnet Demo Vault
                  │                                         │
                  └────────────────────┬────────────────────┘
                                       ▼
                        INDEPENDENT ON-DEVICE DECODING
               Wire (Legacy/v0 + ALT) · Squads v4 · Token-2022 TLV
                                       │
                                       ▼
                          NORMALIZED REVIEW MODEL
              ┌────────────────────────┼────────────────────────┐
              ▼                        ▼                        ▼
        Asset Changes            Market Quality        Permission Changes
    (5 distinct metrics)      (CoinGecko / Worker)   (Existing vs. Proposed)
              │                        │                        │
              └────────────────────────┼────────────────────────┘
                                       ▼
                                USER DECISION
        Cancel / Continue to website  ·  Continue to wallet (Any MWA 2.0 Wallet)
                                       ▼
                            CONFIRMATION & HISTORY
                     Transaction / Proposal Status · Explorer
```

### Repository Structure

- [`app/`](app/) — Pure Kotlin + Jetpack Compose Android app (`app.gatolana.mobile`, `SunlitTheme`):
  - `solana/wire/` — `CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder` + ALT resolution (skipping 56-byte ALT header).
  - `solana/token2022/` — `Token2022Inspector` decoding Mint (82B) + `AccountType` (byte 165) + TLV extensions.
  - `solana/squads/` — `MultisigAccountDecoder`, `ProposalAccountDecoder`, `VaultTransactionDecoder` (full header including `Vec<u8> ephemeralSignerBumps`), `VaultMessageDecoder`, and local `proposalApprove`/`proposalReject` instruction builder & unsigned transaction validator.
  - `solana/review/` — `InstructionResolver`, `AssetChangeAnalyzer`, `PermissionAnalyzer`, `TransactionReviewBuilder`, `ProposalReviewState`.
  - `wallet/` — `WalletRegistry` (generic `solana-wallet://` discovery & MWA capability detection), `SeekerWalletManager` (multi-wallet MWA 2.0 connect/switch, direct transfers, raw tx & Squads signing), `IndependentVerificationGate`.
  - `data/` — `GateIntentParser` (6 token platforms, pool URLs, `solana:`, `gatolana://review-tx`, `gatolana://proposal`), `SolanaRpcClient`, `ProxyApiClient`, `HistoryStore`, `Models`, `AppViewModel`.
  - `ui/` — `HomeScanScreen`, `TokenResultSheet` (immediate expanded QR bottom sheet), `TransactionReviewScreen`, `TechnicalDetailsScreen`, `ConfirmationHistoryScreen`, `QrScannerView`, `ReviewCards`.
  - `GateActivity.kt` — Translucent review bottom-sheet activity (`launchMode="standard"`, `excludeFromRecents="true"`, zero background services) for 6 token domains, `ACTION_PROCESS_TEXT`, `ACTION_SEND`, `solana:`, and `gatolana://`.
- [`worker/`](worker/) — Cloudflare Worker (Hono TypeScript):
  - `src/services/rpcPool.ts` — `ResilientSolanaRpcPool` with bounded retry/backoff and automatic failover across Devnet RPC endpoints.
  - `src/services/marketDataProvider.ts` & `cache.ts` — CoinGecko / GeckoTerminal `MarketDataProvider` with edge caching and pool-to-mint resolution (`/v1/market/resolve-pool`).
  - `src/routes/demo.ts` — Per-session Devnet Squads v4 2-of-2 Demo Vault provisioning state machine (`@sqds/multisig`) with KV stage checkpoints and idempotent resume.
  - `src/routes/review.ts` — Proposal enrichment, unsigned vote builder, read-only Mainnet token review, and SGT/SKR inspection.
  - `src/routes/wellKnown.ts` — `/health`, `/.well-known/assetlinks.json`, `/privacy`, `/terms`.
  - `public/` — 1-page CDN-free **Desktop QR Web App** (`index.html`, `app.js`, `qr.js`, `styles.css`, `privacy.html`, `terms.html`, `icon.svg`, `favicon.png`).
- [`test-vectors/`](test-vectors/) — Deterministic binary fixtures (`*.bin` + `*.expected.json` + `manifest.json` SHA-256) generated from official `@sqds/multisig`, `@solana/web3.js`, and `@solana/spl-token` and verified byte-for-byte by Kotlin JUnit tests.
- [`scripts/`](scripts/) — [`generate-test-vectors.mjs`](scripts/generate-test-vectors.mjs), [`verify-apk-no-secrets.mjs`](scripts/verify-apk-no-secrets.mjs), and [`verify-ui-no-ai-copy.mjs`](scripts/verify-ui-no-ai-copy.mjs).
- [`dapp-store/`](dapp-store/) — Solana Mobile dApp Store [`config.yaml`](dapp-store/config.yaml), [`PRIVACY.md`](dapp-store/PRIVACY.md), brand icon, and asset capture guide.
- [`.github/workflows/ci.yml`](.github/workflows/ci.yml) — Worker tests, repo/APK secret scan, UI copy audit, Android unit tests, Debug APK artifact, and optional signed ABI-split Release APKs.

---

## Wallet Compatibility Matrix

Gatolana uses the standard Android **Mobile Wallet Adapter (MWA 2.0)** protocol (`solana-wallet://`) via `WalletRegistry` and `SeekerWalletManager` with zero wallet-vendor hardcoding. It queries installed `solana-wallet://` handlers via `PackageManager`, records reported transaction version capabilities (`legacy` / `v0`), supports `signAndSendTransactions` with automatic `signTransactions` + RPC broadcast fallback, and clears cached authorization tokens on **Switch wallet** to reopen the OS wallet picker.

| Wallet | Integration Path | MWA Signing & Switch Support | Verification Status |
|---|---|---|---|
| **Phantom** | Standard MWA 2.0 (`solana-wallet://`) + Digital Asset Links (`/.well-known/assetlinks.json`, `/favicon.png`) | Connect, Switch wallet, direct transfer / `solana:` / `review-tx` / Squads signing | **Compatible via MWA — pending live device test** |
| **Solflare** | Standard MWA 2.0 (`solana-wallet://`) | Connect, Switch wallet, direct transfer / `solana:` / `review-tx` / Squads signing | **Compatible via MWA — pending live device test** |
| **Backpack** | Standard MWA 2.0 (`solana-wallet://`) | Connect, Switch wallet, direct transfer / `solana:` / `review-tx` / Squads signing | **Compatible via MWA — pending live device test** |
| **Seeker Seed Vault** | Standard MWA 2.0 / Seeker Connect (`solana-wallet://`) | Connect, Switch wallet, direct transfer / `solana:` / `review-tx` / Squads signing | **Compatible via MWA — pending live device test** |
| **FakeWallet** | Standard MWA 2.0 (`solana-wallet://`, Devnet QA wallet) | Connect, Switch wallet, direct transfer / `solana:` / `review-tx` / Squads signing | **Compatible via MWA — pending live device test** |
| **Other MWA 2.0 Wallets** | Generic `solana-wallet://` discovery | Automatic detection via `PackageManager`; falls back to `signTransactions` + RPC broadcast when `signAndSendTransactions` is unavailable | **Compatible via MWA — pending live device test** |

> **Status Honesty:** Automated MWA bridge, `WalletRegistry` discovery/capability parsing, `Switch wallet` cache-reset, and `IndependentVerificationGate` unit tests run in CI and on headless Linux VPS. Physical device / Android Emulator testing with installed wallets (Phantom, Solflare, Backpack, Seeker Seed Vault, FakeWallet) has not been executed from the headless VPS and will only be marked **Verified on Emulator/Seeker** after real interactive runs are observed and recorded.

---

## Automatic Link Review Setup

Gatolana's `GateActivity` declares scoped `ACTION_VIEW` HTTPS intent filters (with zero `AccessibilityService`, zero background monitoring, and zero screen-scraping popups) for **6 Solana token platforms**:

| # | Platform | Supported Hosts | Supported Path Prefixes | Resolution Method |
|---|---|---|---|---|
| 1 | **Pump.fun** | `pump.fun`, `www.pump.fun` | `/coin/` | Direct mint extraction on-device |
| 2 | **DexScreener** | `dexscreener.com` | `/solana/` | Pool-to-base-mint resolution via Worker `/v1/market/resolve-pool` |
| 3 | **Solscan** | `solscan.io` | `/token/` | Direct mint extraction on-device |
| 4 | **Birdeye** | `birdeye.so`, `www.birdeye.so` | `/token/` | Direct mint extraction on-device |
| 5 | **Jupiter** | `jup.ag`, `www.jup.ag` | `/swap/`, `/tokens/` | Direct mint extraction on-device |
| 6 | **GeckoTerminal** | `geckoterminal.com`, `www.geckoterminal.com` | `/solana/pools/`, `/solana/tokens/` | Direct mint (`/tokens/`) or Worker `/v1/market/resolve-pool` (`/pools/`) |

### Enabling Automatic Link Review on Android 12+ (API 31+)

1. Open Gatolana and locate the **Link review** card on the Home screen.
2. Tap **Open Android link settings** (launches Android's `Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` directly for `app.gatolana.mobile`).
3. Enable **Open supported links** and check the 6 token domains above.
4. When a supported link opens in Gatolana, the bottom sheet shows token details, liquidity, 24h volume, Top 10 holder share (when available), and SPL/Token-2022 permissions immediately — with two actions:
   - **Cancel:** Closes `GateActivity` (`finish()`) and returns directly to the calling app (Telegram, X, Discord, Chrome, etc.).
   - **Continue to website:** Resolves an external HTTPS browser via `PackageManager` while explicitly excluding `app.gatolana.mobile` and preserving the full `originalUrl` (including query parameters), preventing redirect loops.

### Android `DomainVerificationManager` & Custom Tabs Limits

- **Manual opt-in required for third-party domains:** Android's `DomainVerificationManager` (API 31+) only auto-verifies domains that serve Gatolana's own `/.well-known/assetlinks.json` (such as `gatolana-worker.hiehie3829.workers.dev`). Because Gatolana does not own `pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, or `geckoterminal.com`, Android requires users to opt in manually via "Open by default" settings before links route automatically to Gatolana.
- **Custom Tabs / in-app browser behavior:** Some external apps (such as Telegram, X, Discord, or in-app browsers) open tapped links inside **Android Custom Tabs** or embedded WebViews instead of dispatching a top-level `ACTION_VIEW` intent. When an app keeps links inside its built-in browser, either enable "Open in external browser" in that app's settings or use Gatolana's always-available fallback entry points: **Share → Inspect in Gatolana** (`ACTION_SEND`) or **Highlight text → Check with Gatolana** (`ACTION_PROCESS_TEXT`).

---

## Android / MWA Boundary Honesty

Gatolana is transparent about what Android's security model and Mobile Wallet Adapter allow:

- **What Gatolana inspects and warns on before signing:** Every flow initiated inside or routed into Gatolana:
  1. Supported `ACTION_VIEW` token links (the 6 domains above)
  2. In-app QR scans (`HomeScanScreen` → immediate `TokenResultSheet` or `TransactionReviewScreen`)
  3. Highlighted addresses/links (`ACTION_PROCESS_TEXT`) and shared text/URLs (`ACTION_SEND`)
  4. `solana:` payment/transfer URIs
  5. Direct non-Squads SOL, SPL Token, and Token-2022 transfers (`Review transaction`)
  6. Raw unsigned transactions passed via `gatolana://review-tx?tx=<base64>&cluster=<devnet|mainnet-beta>`
  7. Squads v4 multisig proposals (`gatolana://proposal?multisig=<PDA>&index=<U64>&cluster=<CLUSTER>`)
- **What Gatolana cannot intercept:** Gatolana **cannot** intercept, hook, or pause external dApp-to-wallet signing sessions directly (for example, a third-party website or dApp communicating directly with Phantom or Solflare over MWA or an in-wallet browser) without explicit browser or dApp integration (such as handing off unsigned payloads to `gatolana://review-tx`). Gatolana intentionally avoids `AccessibilityService`, overlay hijacking, and background monitoring.

---

## Phantom / Digital Asset Links Verification

To ensure MWA wallets such as Phantom can verify Gatolana's dApp identity without unverified-app warnings:

1. **MWA `DappIdentity` (`SeekerWalletManager.kt`):**
   - `name = "Gatolana"`
   - `uri = "https://gatolana-worker.hiehie3829.workers.dev"` (exact HTTPS origin, no trailing slash)
   - `icon = "/favicon.png"` (leading-slash relative path resolved against `uri`)
2. **Android App Links (`AndroidManifest.xml`):**
   - `GateActivity` declares `<intent-filter android:autoVerify="true">` for `https://gatolana-worker.hiehie3829.workers.dev` (`/proposal`, `/token`, `/review`).
3. **Certificate Fingerprint Match (`/.well-known/assetlinks.json`):**
   Verify that the signed Release APK's SHA-256 certificate digest matches the live `assetlinks.json` manifest byte-for-byte:

```bash
# 1. Print signing certificate SHA-256 from the signed Release APK
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-arm64-v8a-release.apk

# 2. Fetch live Digital Asset Links manifest and compare sha256_cert_fingerprints
curl -fsSL https://gatolana-worker.hiehie3829.workers.dev/.well-known/assetlinks.json
```

Expected SHA-256 fingerprint for the release keystore:
`4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`

---

## How CoinGecko API Is Used

CoinGecko market data powers Gatolana's review surfaces without embedding any API key inside the Android APK or Git repository:

1. **Transaction Value Review (Asset Changes & Market Quality):**
   - Alongside decoded on-chain transfer amounts and SPL/Token-2022 permissions, Gatolana displays Mainnet market quality metrics: **Reference Price (USD)**, **24h price change**, **Largest Pool Liquidity (USD)**, **Pool Age (days)**, **24h Volume (USD)**, **24h Trade Count**, and **Top 10 Holder Share (%)** (populated when Pro/Analyst tier is enabled).
2. **Read-Only Mainnet Token Inspection & Pool Resolution:**
   - Available from the Home screen, immediate QR result bottom sheet, Mobile Gate link/share/text intents (`GET /v1/review/token/:mint?cluster=mainnet-beta`, `GET /v1/market/tokens`, and `GET /v1/market/resolve-pool`), and the Desktop QR Web App's Mainnet Token Preview widget.

### Keyless Default & Drop-In Pro/Analyst Upgrade (`MarketDataProvider`)

- **Default Keyless Mode:** Uses CoinGecko Public `/simple/price` and GeckoTerminal Public Solana endpoints (`/networks/solana/tokens/multi`, `/info`, `/pools`, `/ohlcv/hour`, `/trades`, `/search/pools`) through Cloudflare Worker caching.
- **Automatic Pro/Analyst Mode:** When `COINGECKO_API_KEY` is configured on Cloudflare Workers via `npx wrangler secret put COINGECKO_API_KEY`, `MarketDataProvider` automatically switches to `pro-api.coingecko.com` (adding `/top_holders` and higher rate limits) with zero APK rebuild required.
- **Zero Secrets in APK:** The Android app only calls the Gatolana Worker proxy (`GATOLANA_WORKER_BASE_URL`) and never embeds CoinGecko credentials or `pro-api.coingecko.com` headers.

### Data Honesty & Attribution Rules

- **5 Distinct Value Measurements (Never Collapsed):** `Requested amount`, `Minimum received`, `Simulated received` (only when Squads-context simulation legitimately provides balance deltas), `CoinGecko reference`, and `Confirmed received` (only post-confirmation).
- **Missing Price Rule:** Missing CoinGecko prices are never coerced to `$0.00`. When unavailable, Gatolana sets `referencePriceUsd = null` and displays: **`Reference price unavailable — unable to estimate received value`**.
- **Not a Safety Endorsement:** Presence of a token on CoinGecko never implies safety.
- **Devnet vs. Mainnet Separation:** Devnet demonstration tokens are explicitly tagged `Devnet demo asset` (`isDevnetDemoAsset = true`). Mainnet reference prices (e.g. SOL/USDC reference) are explicitly tagged `marketReferenceCluster = "mainnet-beta"`.
- **Attribution:** All market API responses and UI surfaces display **`Data provided by CoinGecko`** / **`Data by CoinGecko`** linking to [https://www.coingecko.com](https://www.coingecko.com).

---

## How Solana Is Used

1. **Direct Pre-Sign Review & Multi-Wallet Signing (No Squads Required):**
   - `GateActivity` and `TransactionReviewScreen` decode and inspect `solana:` payment/transfer requests, direct SOL/SPL/Token-2022 transfers (Devnet & Mainnet), and raw unsigned transactions (`gatolana://review-tx?tx=<base64>&cluster=...`) through `LegacyMessageDecoder` / `VersionedMessageDecoder` and `IndependentVerificationGate` before invoking the user's selected MWA 2.0 wallet.
2. **Pure Kotlin On-Chain Decoders & Cross-Language Byte Vectors:**
   - Wire decoders (`CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder` + ALT 56-byte header skip).
   - Squads v4 Borsh account & message decoders (`Multisig`, `Proposal`, `VaultTransaction` including `Vec<u8> ephemeralSignerBumps`, `VaultTransactionMessage`) plus local `proposalApprove`/`proposalReject` construction and unsigned transaction verification.
   - Token-2022 TLV extension inspector (`Mint` 82B + `AccountType` byte 165 + `u16 type, u16 len`) implementing exact `spl_token_2022::extension::ExtensionType` numeric tags:
     - `1` (`TransferFeeConfig`), `6` (`DefaultAccountState`), `9` (`NonTransferable`), `12` (`PermanentDelegate`), `14` (`TransferHook`), `18` (`MetadataPointer`), `21` (`TokenGroup`), `23` (`TokenGroupMember`).
   - Transaction categorization (`TRANSFER`, `SWAP`, `PERMISSION_CHANGE`, `MULTI_ACTION`, `UNKNOWN`) — ordinary outgoing transfers are never displayed as `-100%` loss, and **Existing Token Permissions** are separated from **Changes in This Proposal**.
   - Every decoder is unit-tested against binary fixtures in [`test-vectors/`](test-vectors/) generated directly from `@sqds/multisig`, `@solana/web3.js`, and `@solana/spl-token`.
3. **Optional Squads Protocol v4 Co-Signer & Per-Session Devnet Demo Vault:**
   - Default network for demo sessions is **Solana Devnet** (displayed clearly on a single-line cluster badge across Android and the Desktop QR Web App).
   - Because Squads v4 `proposal_vote` requires voter membership on-chain, `POST /v1/demo/session` provisions an isolated 2-of-2 Squads v4 Devnet multisig per reviewer (`Member 1: DemoProposer [Initiate, Vote, Execute]`, `Member 2: JudgeWallet [Vote, Execute]`) using a KV-checkpointed, idempotent state machine (`SESSION_CREATED → MULTISIG_CREATED → VAULT_FUNDED → DEMO_ASSETS_READY → PROPOSALS_CREATED → PROPOSALS_ACTIVATED → FIRST_VOTES_CONFIRMED → READY_FOR_JUDGE`) backed by `ResilientSolanaRpcPool` (multi-RPC failover with bounded backoff to recover from HTTP `429`/transient RPC errors).
   - Strictly validates `genesisHash === DEVNET_GENESIS_HASH` and refuses Mainnet execution on demo endpoints.
   - Stages two real Devnet proposals:
     - **Proposal A (Token-2022 Trap):** Interacts with a Devnet Token-2022 mint carrying elevated permissions (active Mint Authority, `TransferFeeConfig`, `PermanentDelegate`, delegate/approval trap) — intended for reviewer **Reject**.
     - **Proposal B (Clean Transfer):** Standard Devnet SOL transfer with no permission changes — intended for reviewer **Approve** (and **Execute**).

---

## RPC & Backend Trust Assumptions

Gatolana is designed around **independent on-device verification**:

| Component | What It Provides | Trust Boundary & Verification |
|---|---|---|
| **Desktop QR Web App (`worker/public/`)** | Renders `gatolana://proposal?multisig=<PDA>&index=<U64>&cluster=<CLUSTER>` QR codes and optional status previews | **Untrusted for transaction contents.** QR codes encode proposal identifiers only — no amounts, recipients, permissions, or unsigned tx bytes. |
| **Cloudflare Worker (`worker/`)** | CoinGecko market quality proxy, pool-to-mint resolution, Devnet Demo Vault proposer, optional proposal enrichment, optional unsigned vote tx builder | **Untrusted for blind signing.** Android independently reads on-chain accounts from Solana RPC (`verifiedLocallyOnDevice = true`) and locally validates every instruction, PDA, member pubkey, and action before handing a transaction to MWA. A compromised Worker cannot silently redirect funds or swap a Reject into an Approve without failing local validation, though it could serve stale/missing market prices. |
| **Solana RPC Provider** | Supplies on-chain account bytes (`Multisig`, `Proposal`, `VaultTransaction`, `AddressLookupTable`, SPL/Token-2022 `Mint`), recent blockhash, and tx broadcast | **Required for state authenticity.** Android trusts the configured Solana RPC endpoint (`SOLANA_DEVNET_RPC_URL` / `SOLANA_MAINNET_RPC_URL`) to return accurate finalized/confirmed account state. For high-value Mainnet usage, point the app to a dedicated/self-hosted RPC. |
| **External Wallet (MWA 2.0)** | Holds private keys and executes user-approved Ed25519 signing | Gatolana never touches private keys; the external wallet remains the final signing authority. |

---

## 2-of-2 Demo vs. 2-of-3 Production Recovery Recommendation

- **Why 2-of-2 in the Demo:** The Devnet Demo Vault uses a **2-of-2** Squads v4 multisig (`DemoProposer` + `JudgeWallet`) so a reviewer can clearly see the two-device co-signing workflow (*laptop proposes, Seeker verifies and casts the deciding Approve or Reject vote*).
- **Production Mainnet Recommendation:** Do **not** store real production funds in a 2-of-2 multisig without recovery planning — losing either your laptop or your mobile device permanently locks the vault. For Mainnet funds, configure a **2-of-3** Squads v4 multisig adding a third **independent offline/cold recovery key** stored separately.

---

## Exact SGT vs. Device & Signing Origin Distinction

`GET /v1/seeker/verify?wallet=<PUBKEY>` performs read-only Solana Mainnet inspection for Seeker Genesis Token (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`) and SKR balance, explicitly separating **four independent properties** that are never conflated:

| # | Property | Field (`SeekerVerifyResponse`) | Verifiability |
|---|---|---|---|
| 1 | **Wallet owns a valid SGT on Mainnet** | `ownsValidSgt`, `sgtMint`, `sgtGroupAddress` | Verifiable on-chain via Mainnet RPC (Token-2022 `TokenGroupMember` matching SGT group address). |
| 2 | **Wallet currently connected via MWA** | `walletConnectedViaMwa` | Session-scoped Android MWA 2.0 authorization state. |
| 3 | **Device running the Android app** | `deviceRunningAppLabel` | Reported only by the Android client (`Build.MODEL` / local context) — **not verifiable by Solana RPC**. |
| 4 | **Hardware origin of the signing key** | `signingKeyHardwareOrigin` | **Not verifiable via RPC** (displayed with neutral styling) — proving hardware-backed key storage requires cryptographic wallet/hardware attestation. |

---

## Desktop QR Web App & Legal Routes

Served from the Cloudflare Worker (`worker/public/` + `worker/src/routes/wellKnown.ts`):
- `/` — 1-page **Desktop QR Web App** (Sunlit theme `#F5F7FB` / `#FFFFFF` / `#2457E6`): read-only browser wallet connect or manual address paste, Per-Session Devnet Demo Vault launcher, manual Squads v4 proposal QR generator (self-contained pure-JS ISO/IEC 18004 SVG QR encoder, zero CDN), live Proposal status polling, and CoinGecko Mainnet token preview widget with `Data provided by CoinGecko` attribution.
- `/privacy` (`privacy.html`) — Non-custodial Privacy Policy.
- `/terms` (`terms.html`) — Informational Review Terms of Use.
- `/.well-known/assetlinks.json` — Android Digital Asset Links for `app.gatolana.mobile`.
- `/health` — Worker health, default cluster, and active CoinGecko tier (`keyless` vs `pro`).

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

### 2. Android Unit Tests (Including Cross-Language `test-vectors/`) & Debug APK

```bash
./gradlew testDebugUnitTest assembleDebug
```

### 3. UI Copy Audit (Zero Forbidden Marketing Terms)

Scans Kotlin string literals in `app/src/main/java/**/*.kt` and string resources in `app/src/main/res/values/strings.xml` for forbidden AI marketing copy:

```bash
node scripts/verify-ui-no-ai-copy.mjs
```

Expected passing output: `PASS: 0 forbidden AI copy words found.`

### 4. Secret Scan (Repository + Built APKs)

Scans repository files (checking for forbidden secret files and leaked tokens) and unzips every entry in built APKs (`classes*.dex`, `AndroidManifest.xml`, `resources.arsc`, `assets/`, `res/`, both UTF-8 and UTF-16LE):

```bash
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/debug
```

Expected passing output: `PASS: 0 secrets matched (...)`.

### 5. Signed ABI-Split Release APKs (`arm64-v8a`, `x86_64`, `universal`) & Asset Links Check

Keep your release keystore strictly outside the repository (`.gitignore` excludes `*.jks`, `*.keystore`, `.env`, `.dev.vars`, `keystore.properties`). `app/build.gradle.kts` reads `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` (with `GATOLANA_KEYSTORE_*` fallback for GitHub Actions), and builds `arm64-v8a`, `x86_64`, and `universal` APKs by default (`-PenableAbiSplits=false` disables splits):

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
```

### 6. Cloudflare Worker Secret Provisioning & Deploy

Provision optional/required secrets strictly via Wrangler (never commit to Git or `wrangler.toml`):

```bash
cd worker
npx wrangler secret put COINGECKO_API_KEY          # Optional: enables CoinGecko Pro/Analyst tier
npx wrangler secret put DEMO_PROPOSER_SECRET_KEY   # Required for live Devnet Demo Vault provisioning
npx wrangler deploy
```

### 7. Deterministic Test Vector Regeneration

```bash
node scripts/generate-test-vectors.mjs
```

---

## Live Deployment & V2 (2.0.0) Release Artifacts

- **Cloudflare Worker URL:** [https://gatolana-worker.hiehie3829.workers.dev](https://gatolana-worker.hiehie3829.workers.dev) (**Deployed Version ID:** `826cdc84-0ffe-4880-bbdb-04aa3f823951`)
  - `GET /health` — `HTTP 200` (`clusterDefault: "devnet"`, `marketDataTier: "pro"`, `demoProposerConfigured: true`)
  - `GET /.well-known/assetlinks.json` — `HTTP 200` (`app.gatolana.mobile`, SHA-256 `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`)
  - `GET /favicon.png` — `HTTP 200` (`image/png`, `809` bytes)
  - `GET /v1/market/resolve-pool?dex=dexscreener&pool=58oQChx4yWmvKdwLLZzBi4ChoCc2fqCUWBkwMihLYQo2` — `HTTP 200` (resolved `SOL / USDC` → `So11111111111111111111111111111111111111112`, `resolvedBy: "coingecko-pro"`)
  - `GET /v1/review/token/EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v` — `HTTP 200` (USDC Mainnet market quality + Mint/Freeze authority)
  - `GET /v1/review/token/So11111111111111111111111111111111111111112?cluster=devnet` — `HTTP 200` (Devnet RPC live via `solana-devnet.gateway.tatum.io`)
- **VPS-Verified Automated V2 Checks:**
  - Worker TypeScript & Vitest (`cd worker && npm run typecheck && npm test`): **4 test files, 56 tests passed** (`0` OnFinality runtime references)
  - Android JUnit (`./gradlew testDebugUnitTest`): **12 test suites, 69 tests passed, 0 failed, 0 skipped**
  - UI copy audit (`node scripts/verify-ui-no-ai-copy.mjs`): **`PASS: 0 forbidden AI copy words found.`**
  - Secret & APK binary audit (`node scripts/verify-apk-no-secrets.mjs /srv/workspace/reports/gatolana/*.apk`): **`PASS: 0 secrets matched (scanned 124 repo files, 4 APK(s), 1690 APK entries).`**
  - `apksigner verify --verbose --print-certs`: All 3 V2 Release APKs **`Verifies`** (APK Signature Scheme v2, RSA-4096, SHA-256 cert digest `4ed3a19f25de2075fe517ae3720f4d15cdc0366b8df4d7ef16bf444368f46666`, matching live `/.well-known/assetlinks.json`)
- **Live Gate U0 Status (Demo Vault `POST /v1/demo/session`):**
  - **Devnet RPC connectivity & simulation verified:** `POST /v1/demo/session` reached `solana-devnet.gateway.tatum.io` cleanly with `0` HTTP `429`/`403` errors (`HTTP 202`, `X-Gatolana-Rpc-Host: solana-devnet.gateway.tatum.io`, `failoverCount: 0`, `retryCount: 0`, `lastCompletedStage: "SESSION_CREATED"`).
  - **Pending human Devnet SOL top-up:** Full 3/3 on-chain Demo Vault provisioning is blocked solely because `DEMO_PROPOSER_PUBLIC_KEY` (`GQf6ZiSMgEdrzeHjwTeVDn3LaEPww7sxv2KBnXci3RrX`) currently holds `0` Devnet SOL and public Devnet RPC `requestAirdrop` is closed (`code: 410`). Fund `GQf6ZiSMgEdrzeHjwTeVDn3LaEPww7sxv2KBnXci3RrX` with ~1–2 Devnet SOL via [https://faucet.solana.com](https://faucet.solana.com) and re-run 3 consecutive `POST /v1/demo/session` calls (no code changes or Worker redeploy required).
- **V2 (2.0.0) Signed Release APKs (R8 minified + resource-shrunk, APK Signature Scheme v2 RSA-4096):**

| Artifact | Target ABI | Size (bytes) | Size (MiB) | SHA-256 |
|---|---|---:|---:|---|
| `gatolana-arm64-release.apk` | `arm64-v8a` | `2,834,639` | `2.70 MiB` | `4ebda2c277a11763a560fd0995a178ff0b09b297e189dced5d45976605d11eab` |
| `gatolana-x86_64-release.apk` | `x86_64` | `2,851,110` | `2.72 MiB` | `110de77614563620a3c97877c0e538e923bc0f2c61a16d93f4d4838af3b9c2d0` |
| `gatolana-universal-release.apk` | `arm64-v8a` + `x86_64` | `3,064,873` | `2.92 MiB` | `e200b3ba3cd1533e77b0e023a7e3aff53b8eddc671be8f6cf95de52acfb4122e` |

---

## Manual QA on Physical Device / Emulator

Automated unit tests, byte-vector checks, Worker Vitest, live Cloudflare deployment, UI copy audit, release signing, `apksigner` checks, and secret scanning run on headless Linux VPS. The following interactive gates require a physical Android device / Solana Seeker or Android Emulator with installed wallets:

1. **U1 — Automatic Link Review (External Apps):**
   - Enable the 6 token domains via **Link review → Open Android link settings**, then tap real token links from Telegram / X / Discord / Chrome (`pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com`).
   - Verify immediate bottom sheet (0 scroll, no wallet required), **Cancel** returns cleanly to the calling app, and **Continue to website** opens the external browser without looping.
2. **U3 — Universal MWA Wallet Switching & Direct Pre-Sign Review:**
   - Test **Connect wallet** and **Switch wallet** across installed MWA wallets (Phantom, Solflare, Backpack, Seeker Seed Vault, FakeWallet).
   - Review and sign a `solana:` payment URI or direct SOL/SPL transfer without creating a Squads vault.
3. **U4 — Squads v4 Co-Signer & Devnet Demo Vault:**
   - Expand **Squads v4 Co-Signer → Start Devnet Demo Session**, inspect Proposal A (Token-2022 trap) → sign **Reject**, inspect Proposal B (clean SOL transfer) → sign **Approve** (+ **Execute**), and verify signatures on Solana Devnet Explorer.
4. **U5 — Phantom Identity, dApp Store Media & Demo Video:**
   - Install signed V2 Release APK on a device with Phantom to confirm verified dApp identity & icon via Digital Asset Links.
   - Capture 4 real screenshots (`dapp-store/assets/screenshots/01-home-scan.png` through `04-confirmation-history.png`), create `dapp-store/assets/banner-1200x600.png`, and record a ≤3-minute demo walkthrough.
