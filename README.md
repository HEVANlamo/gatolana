# Gatolana

> *Your laptop proposes. Your Seeker verifies. You decide.*

An independent, non-custodial transaction review and approval application for Solana (`app.gatolana.mobile`), built with **Pure Kotlin + Jetpack Compose (Material 3)** and paired with a **Cloudflare Workers (Hono TypeScript)** market-data proxy and **Desktop QR Companion**.

---

## Architecture Overview

```text
                        GATOLANA (Pure Kotlin / Android)
                   Review Solana transactions before signing
                                       │
                  ┌────────────────────┴────────────────────┐
                  │                                         │
       Desktop QR Companion                       Mobile Gate Intents
   (Squads v4 2-of-2 · ID-only QR)      (ACTION_PROCESS_TEXT / ACTION_SEND / solana:)
                  │                                         │
                  └────────────────────┬────────────────────┘
                                       ▼
                        INDEPENDENT ON-DEVICE DECODING
               Wire (Legacy/v0 + ALT) · Squads v4 · Token-2022 TLV
                                       │
                                       ▼
                           TRANSACTION VALUE REVIEW
              ┌────────────────────────┼────────────────────────┐
              ▼                        ▼                        ▼
        Asset Changes            Market Quality        Permission Changes
    (5 distinct metrics)      (CoinGecko / Worker)   (Existing vs. Proposal)
              │                        │                        │
              └────────────────────────┼────────────────────────┘
                                       ▼
                                USER DECISION
                   Approve / Reject via MWA 2.0 / Seeker Connect
                                       ▼
                            CONFIRMATION & HISTORY
                      Proposal Status · Signature · Explorer
```

### Repository Structure

- [`app/`](app/) — Pure Kotlin + Jetpack Compose Android app (`app.gatolana.mobile`, `SunlitTheme`):
  - `solana/wire/` — `CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder` + ALT resolution (skipping 56-byte ALT header).
  - `solana/token2022/` — `Token2022Inspector` decoding Mint (82B) + `AccountType` (byte 165) + TLV extensions.
  - `solana/squads/` — `MultisigAccountDecoder`, `ProposalAccountDecoder`, `VaultTransactionDecoder` (full header including `Vec<u8> ephemeralSignerBumps`), `VaultMessageDecoder`, and local `proposalApprove`/`proposalReject` instruction builder & unsigned transaction validator.
  - `solana/review/` — `InstructionResolver`, `AssetChangeAnalyzer`, `PermissionAnalyzer`, `TransactionReviewBuilder`, `ProposalReviewState`.
  - `wallet/` & `data/` — `SeekerWalletManager` (MWA 2.0 / Seeker Connect), `SolanaRpcClient`, `ProxyApiClient`, `HistoryStore`, `GateIntentParser`.
  - `GateActivity.kt` — Translucent review sheet with zero background services for `ACTION_PROCESS_TEXT`, `ACTION_SEND`, `solana:`, and `gatolana://`.
- [`worker/`](worker/) — Cloudflare Worker (Hono TypeScript):
  - `src/services/marketDataProvider.ts` & `cache.ts` — CoinGecko / GeckoTerminal `MarketDataProvider` with edge caching.
  - `src/routes/demo.ts` — Per-session Devnet Squads v4 2-of-2 Demo Vault provisioning state machine (`@sqds/multisig`).
  - `src/routes/review.ts` — Proposal enrichment, unsigned vote builder, read-only Mainnet token review, and SGT/SKR inspection.
  - `src/routes/wellKnown.ts` — `/health`, `/.well-known/assetlinks.json`, `/privacy`, `/terms`.
  - `public/` — 1-page CDN-free **Desktop QR Companion** (`index.html`, `app.js`, `qr.js`, `styles.css`, `privacy.html`, `terms.html`, `icon.svg`, `favicon.png`).
- [`test-vectors/`](test-vectors/) — Deterministic binary fixtures (`*.bin` + `*.expected.json` + `manifest.json` SHA-256) generated from official `@sqds/multisig`, `@solana/web3.js`, and `@solana/spl-token` and verified byte-for-byte by Kotlin JUnit tests.
- [`scripts/`](scripts/) — [`generate-test-vectors.mjs`](scripts/generate-test-vectors.mjs) and [`verify-apk-no-secrets.mjs`](scripts/verify-apk-no-secrets.mjs).
- [`dapp-store/`](dapp-store/) — Solana Mobile dApp Store [`config.yaml`](dapp-store/config.yaml), [`PRIVACY.md`](dapp-store/PRIVACY.md), brand icon, and asset capture guide.
- [`.github/workflows/ci.yml`](.github/workflows/ci.yml) — Worker tests, repo/APK secret scan, Android unit tests, Debug APK artifact, and optional signed ABI-split Release APKs.

---

## How CoinGecko API Is Used

CoinGecko market data powers two P0 surfaces in Gatolana without embedding any API key inside the Android APK or Git repository:

1. **Transaction Value Review (Asset Changes & Market Quality):**
   - Alongside decoded on-chain transfer amounts and SPL/Token-2022 permissions, Gatolana displays Mainnet market quality metrics: **Reference Price (USD)**, **24h price change**, **Largest Pool Liquidity (USD)**, **Pool Age (days)**, **24h Volume (USD)**, **24h Trade Count**, and **Top 10 Holder Share (%)** (populated when Pro/Analyst tier is enabled).
2. **P0 Read-Only Mainnet Token Inspection:**
   - Available directly from the Android Home screen, Mobile Gate intents (`ACTION_PROCESS_TEXT` when highlighting a mint address in Telegram/X/Chrome, `ACTION_SEND`), and the Desktop QR Companion's Mainnet Token Preview widget (`GET /v1/review/token/:mint?cluster=mainnet-beta` and `GET /v1/market/tokens`).

### Keyless Default & Drop-In Pro/Analyst Upgrade (`MarketDataProvider`)

- **Default Keyless Mode:** Uses CoinGecko Public `/simple/price` and GeckoTerminal Public Solana endpoints (`/networks/solana/tokens/multi`, `/info`, `/pools`, `/ohlcv/hour`, `/trades`, `/search/pools`) through Cloudflare Worker caching.
- **Automatic Pro/Analyst Mode:** When `COINGECKO_API_KEY` is configured on Cloudflare Workers via `npx wrangler secret put COINGECKO_API_KEY`, `MarketDataProvider` automatically switches to `pro-api.coingecko.com` (adding `/top_holders` and higher rate limits) with zero APK rebuild required.
- **Zero Secrets in APK:** The Android app only calls the Gatolana Worker proxy (`GATOLANA_WORKER_BASE_URL`) and never embeds CoinGecko credentials or `pro-api.coingecko.com` headers.

### Data Honesty & Attribution Rules

- **5 Distinct Value Measurements (Never Collapsed):** `Requested amount`, `Minimum received`, `Simulated received` (only when Squads-context simulation legitimately provides balance deltas), `CoinGecko reference`, and `Confirmed received` (only post-confirmation).
- **Missing Price Rule:** Missing CoinGecko prices are never coerced to `$0.00`. When unavailable, Gatolana sets `referencePriceUsd = null` and displays: **`Reference price unavailable — unable to estimate received value`**.
- **Not a Safety Endorsement:** Presence of a token on CoinGecko never implies safety.
- **Devnet vs. Mainnet Separation:** Devnet demonstration tokens are explicitly tagged `Devnet demo asset` (`isDevnetDemoAsset = true`). Mainnet reference prices (e.g. SOL/USDC reference) are explicitly tagged `marketReferenceCluster = "mainnet-beta"`.
- **Attribution:** All market API responses and UI surfaces display **`Data provided by CoinGecko`** linking to [https://www.coingecko.com](https://www.coingecko.com).

---

## How Solana Is Used

1. **Squads Protocol v4 Multisig Review & Per-Session Devnet Demo Vault:**
   - Default network is **Solana Devnet** (displayed clearly across Android and Desktop Companion).
   - Because Squads v4 `proposal_vote` requires voter membership on-chain, `POST /v1/demo/session` provisions an isolated 2-of-2 Squads v4 Devnet multisig per reviewer (`Member 1: DemoProposer [Initiate, Vote, Execute]`, `Member 2: JudgeWallet [Vote, Execute]`) using a recoverable state machine (`SESSION_CREATED → MULTISIG_CREATED → VAULT_FUNDED → DEMO_ASSETS_READY → PROPOSALS_CREATED → PROPOSALS_ACTIVATED → FIRST_VOTES_CONFIRMED → READY_FOR_JUDGE`).
   - Strictly validates `genesisHash === DEVNET_GENESIS_HASH` and refuses Mainnet execution on demo endpoints.
   - Stages two real Devnet proposals:
     - **Proposal A (Token-2022 Trap):** Interacts with a Devnet Token-2022 mint carrying elevated permissions (active Mint Authority, `TransferFeeConfig`, `PermanentDelegate`, delegate/approval trap) — intended for reviewer **Reject**.
     - **Proposal B (Clean Transfer):** Standard Devnet SOL transfer with no permission changes — intended for reviewer **Approve** (and **Execute**).
   - Independent lifecycle modeling separates `ProposalStatus` (`DRAFT, ACTIVE, APPROVED, REJECTED, EXECUTED, CANCELLED, UNKNOWN`), `ExecutionState` (`NOT_APPROVED, TIMELOCK_PENDING, EXECUTABLE, EXECUTED, UNAVAILABLE`), `SubmissionState`, `MemberPermissions`, `isStale`, and `hasVoted` (following exact Squads v4 rules where proposals approved before becoming stale remain executable).

2. **Pure Kotlin On-Chain Decoders & Cross-Language Byte Vectors:**
   - Wire decoders (`CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder` + ALT 56-byte header skip).
   - Squads v4 Borsh account & message decoders (`Multisig`, `Proposal`, `VaultTransaction` including `Vec<u8> ephemeralSignerBumps`, `VaultTransactionMessage`) plus local `proposalApprove`/`proposalReject` construction and unsigned transaction verification.
   - Token-2022 TLV extension inspector (`Mint` 82B + `AccountType` byte 165 + `u16 type, u16 len`) implementing exact `spl_token_2022::extension::ExtensionType` numeric tags:
     - `1` (`TransferFeeConfig`), `6` (`DefaultAccountState`), `9` (`NonTransferable`), `12` (`PermanentDelegate`), `14` (`TransferHook`), `18` (`MetadataPointer`), `21` (`TokenGroup`), `23` (`TokenGroupMember`).
   - Transaction categorization (`TRANSFER`, `SWAP`, `PERMISSION_CHANGE`, `MULTI_ACTION`, `UNKNOWN`) — ordinary outgoing transfers are never displayed as `-100%` loss, and **Existing Token Permissions** are separated from **Changes in This Proposal**.
   - Every decoder is unit-tested against binary fixtures in [`test-vectors/`](test-vectors/) generated directly from `@sqds/multisig`, `@solana/web3.js`, and `@solana/spl-token`.

3. **Mobile Wallet Adapter (MWA 2.0 / Seeker Connect) & Mobile Gate:**
   - Signing is delegated to external Android wallets (`FakeWallet` or Seeker wallet) via Seeker Connect / MWA 2.0.
   - `GateActivity` handles `ACTION_PROCESS_TEXT`, `ACTION_SEND`, `solana:`, and `gatolana://` URIs without any background services.

---

## RPC & Backend Trust Assumptions

Gatolana is designed around **independent on-device verification** (Architecture Amendment v1.1):

| Component | What It Provides | Trust Boundary & Verification |
|---|---|---|
| **Desktop QR Companion (`worker/public/`)** | Renders `gatolana://proposal?multisig=<PDA>&index=<U64>&cluster=<CLUSTER>` QR codes and optional status previews | **Untrusted for transaction contents.** QR codes encode proposal identifiers only — no amounts, recipients, permissions, or unsigned tx bytes. |
| **Cloudflare Worker (`worker/`)** | CoinGecko market quality proxy, Devnet Demo Vault proposer, optional proposal enrichment, optional unsigned vote tx builder | **Untrusted for blind signing.** Android independently reads on-chain accounts from Solana RPC (`verifiedLocallyOnDevice = true`) and locally validates every instruction, PDA, member pubkey, and vote action before handing a transaction to MWA. A compromised Worker cannot silently redirect funds or swap a Reject into an Approve without failing local validation, though it could serve stale/missing market prices. |
| **Solana RPC Provider** | Supplies on-chain account bytes (`Multisig`, `Proposal`, `VaultTransaction`, `AddressLookupTable`, SPL/Token-2022 `Mint`), recent blockhash, and tx broadcast | **Required for state authenticity.** Android trusts the configured Solana RPC endpoint (`SOLANA_DEVNET_RPC_URL` / `SOLANA_MAINNET_RPC_URL`) to return accurate finalized/confirmed account state. For high-value Mainnet usage, point the app to a dedicated/self-hosted RPC. |
| **External Wallet (MWA 2.0 / Seeker Connect)** | Holds private keys and executes user-approved Ed25519 signing | Gatolana never touches private keys; the external wallet remains the final signing authority. |

---

## 2-of-2 Demo vs. 2-of-3 Production Recovery Recommendation

- **Why 2-of-2 in the Demo:** The Devnet Demo Vault uses a **2-of-2** Squads v4 multisig (`DemoProposer` + `JudgeWallet`) so a reviewer can clearly see the two-device co-signing workflow (*laptop proposes, Seeker verifies and casts the deciding Approve or Reject vote*).
- **Production Mainnet Recommendation:** Do **not** store real production funds in a 2-of-2 multisig without recovery planning — losing either your laptop or your Seeker permanently locks the vault. For Mainnet funds, configure a **2-of-3** Squads v4 multisig adding a third **independent offline/cold recovery key** stored separately.

---

## Exact SGT vs. Device & Signing Origin Distinction

`GET /v1/seeker/verify?wallet=<PUBKEY>` performs read-only Solana Mainnet inspection for Seeker Genesis Token (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`) and SKR balance, explicitly separating **four independent properties** that are never conflated:

| # | Property | Field (`SeekerVerifyResponse`) | Verifiability |
|---|---|---|---|
| 1 | **Wallet owns a valid SGT on Mainnet** | `ownsValidSgt`, `sgtMint`, `sgtGroupAddress` | Verifiable on-chain via Mainnet RPC (Token-2022 `TokenGroupMember` matching SGT group address). |
| 2 | **Wallet currently connected via MWA** | `walletConnectedViaMwa` | Session-scoped Android MWA 2.0 / Seeker Connect authorization state. |
| 3 | **Device running the Android app** | `deviceRunningAppLabel` | Reported only by the Android client (`Build.MODEL` / local context) — **not verifiable by Solana RPC**. |
| 4 | **Hardware origin of the signing key** | `signingKeyHardwareOrigin` | **Unknown via RPC** — proving hardware-backed key storage requires cryptographic wallet/hardware attestation. |

---

## Desktop QR Companion & Legal Routes

Served from the Cloudflare Worker (`worker/public/` + `worker/src/routes/wellKnown.ts`):
- `/` — 1-page **Desktop QR Companion** (Sunlit theme `#F5F7FB` / `#FFFFFF` / `#2457E6`): read-only browser wallet connect or manual address paste, Per-Session Devnet Demo Vault launcher, manual Squads v4 proposal QR generator (self-contained pure-JS ISO/IEC 18004 SVG QR encoder, zero CDN), live Proposal status polling, and CoinGecko Mainnet token preview widget with `Data provided by CoinGecko` attribution.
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

### 3. Secret Scan (Repository + Built APKs)

Scans repository files (checking for forbidden secret files and leaked tokens) and unzips every entry in built APKs (`classes*.dex`, `AndroidManifest.xml`, `resources.arsc`, `assets/`, `res/`, both UTF-8 and UTF-16LE):

```bash
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/debug
```

Expected passing output: `PASS: 0 secrets matched (...)`.

### 4. Signed ABI-Split Release APKs (`arm64-v8a` & `x86_64`)

Keep your release keystore strictly outside the repository (`.gitignore` excludes `*.jks`, `*.keystore`, `.env`, `.dev.vars`, `keystore.properties`):

```bash
GATOLANA_WORKER_BASE_URL="https://<your-worker-domain>" \
GATOLANA_KEYSTORE_PATH="/path/outside/repo/gatolana-release.jks" \
GATOLANA_KEYSTORE_PASSWORD="<store-password>" \
GATOLANA_KEY_ALIAS="<key-alias>" \
GATOLANA_KEY_PASSWORD="<key-password>" \
./gradlew assembleRelease -PenableAbiSplits=true

node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/release
```

### 5. Cloudflare Worker Secret Provisioning & Deploy

Provision optional/required secrets strictly via Wrangler (never commit to Git or `wrangler.toml`):

```bash
cd worker
npx wrangler secret put COINGECKO_API_KEY          # Optional: enables CoinGecko Pro/Analyst tier
npx wrangler secret put DEMO_PROPOSER_SECRET_KEY   # Required for live Devnet Demo Vault provisioning
npx wrangler deploy
```

### 6. Deterministic Test Vector Regeneration

```bash
node scripts/generate-test-vectors.mjs
```

### Current Verification Scope

- Automated build, JUnit byte-vector tests, Worker Vitest suite, and binary APK secret scanning run headless on Linux/CI.
- Interactive on-device QA (clean-install signing on Android Emulator with `FakeWallet` and/or Solana Seeker hardware, real dApp Store screenshots in `dapp-store/assets/screenshots/`, and walkthrough video recording) is tracked separately for physical/emulator QA — no fabricated screenshots are included in this repository.
