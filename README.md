<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/gatolana-logo-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="branding/gatolana-logo-light.svg" />
    <img src="branding/gatolana-logo-light.svg" alt="Gatolana" width="280" />
  </picture>
</p>

<p align="center">
  <b>Inspect links, Token-2022 mint risks, signatures, and wallet exposure before you sign.<br />
  A browser-first, wallet-agnostic Solana review layer for Android and Solana Seeker.</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-native-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Native Android" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin and Jetpack Compose" />
  <img src="https://img.shields.io/badge/Solana%20Mobile-MWA%202.0%20%2F%20Seeker%20Connect-9945FF?style=flat-square&logo=solana&logoColor=white" alt="Solana Mobile MWA 2.0" />
  <img src="https://img.shields.io/badge/Market%20data-CoinGecko%20Pro-8DC63F?style=flat-square" alt="Market data by CoinGecko Pro" />
  <img src="https://img.shields.io/badge/APK-v2.2.0%20%C2%B7%202.82%20MB-2457E6?style=flat-square" alt="Signed Release APK v2.2.0" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0F172A?style=flat-square" alt="MIT License" /></a>
</p>

<p align="center">
  <a href="https://github.com/HEVANlamo/gatolana/releases/latest/download/gatolana-release.apk"><b>Download the APK</b></a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="https://www.youtube.com/watch?v=sQRtMpXBKB4"><b>Demo video</b></a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="https://gatolana.hiehie3829.workers.dev"><b>Web portal</b></a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="#real-device-screenshots-v220">Screenshots</a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="#judge-testing-guide-install-apk--test-on-device">Judge guide</a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="#architecture--repository-layout">Architecture</a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="#privacy--security-guarantees">Privacy</a>&nbsp;&nbsp;&middot;&nbsp;&nbsp;
  <a href="#build-test--verify-locally">Setup</a>
</p>

---

Gatolana sits between everyday mobile links and your external Solana wallet. Set Gatolana as Android's default browser (`ROLE_BROWSER`) to catch lookalike phishing links before pages render, inspect SPL and Token-2022 mint risks directly over token pages and QR codes, preview token-flow and spender-delegate impact on dApp transactions, and send only verified, unsigned payloads to Phantom, Solflare, Backpack, or Seed Vault via Mobile Wallet Adapter (MWA 2.0).

---

## Submission Links

| Resource | URL |
|---|---|
| **Submission Web Portal** | https://gatolana.hiehie3829.workers.dev |
| **3-Minute Demo Video (YouTube)** | https://www.youtube.com/watch?v=sQRtMpXBKB4 |
| **Direct Signed Release APK (`v2.2.0`)** | https://github.com/HEVANlamo/gatolana/releases/latest/download/gatolana-release.apk |
| **GitHub Release & `SHA256SUMS.txt`** | https://github.com/HEVANlamo/gatolana/releases/tag/v2.2.0 |
| **Live Backend API (`/health`)** | https://gatolana-worker.hiehie3829.workers.dev/health |
| **Android App Links (`assetlinks.json`)** | https://gatolana-worker.hiehie3829.workers.dev/.well-known/assetlinks.json |
| **Privacy Policy & Terms** | https://gatolana-worker.hiehie3829.workers.dev/privacy · https://gatolana-worker.hiehie3829.workers.dev/terms |

---

## The Problem & How Gatolana Solves It

1. **Lookalike Links in Chat & Email Apps:** Attackers send spoofed Solana or Seeker claim domains inside Gmail, Telegram, X, and Discord. Gatolana registers as Android's default browser (`ROLE_BROWSER`) and `CustomTabsService` handler, intercepts external links over the calling app in `GateActivity`, flags multi-signal phishing domains, and lets users tap **Go back** straight to the source app. Normal everyday websites load directly inside Gatolana Browser with zero friction prompts.
2. **Counterfeit Tokens, Hidden Token-2022 & Thin Liquidity Traps:** Explorer and DEX links rarely surface spoofed mints, shallow pools, or dangerous mint authorities upfront. When a user taps a token or pool link (pre-navigation or inside client-side Next.js/SPA routing) or scans a QR code, Gatolana checks the mint against an offline canonical registry (`Token identity mismatch`), decodes on-chain authorities (`Mint authority`, `Freeze authority`, `Transfer fee`, `Permanent delegate`), and surfaces CoinGecko market depth (`Liquidity`, `Pool age`, `24h volume`, `Top 10 holders`) before page interaction.
3. **Blind Mobile Signing & Residual Delegates:** Users sign transactions without seeing net token outflows or unlimited SPL token approvals left on-chain. Gatolana's embedded Web3 Browser Firewall exposes a Wallet Standard + `window.solana` provider inside the WebView, decodes SPL/Token-2022/legacy/v0 payloads locally on-device, displays USD-denominated delegate exposure, and lets users revoke active approvals in one MWA transaction.

---

## Real Device Screenshots (`v2.2.0`)

<table>
  <tr>
    <td width="25%" valign="top">
      <img src="docs/screenshots/01-pyusd-token2022-review.jpg" alt="PYUSD Token-2022 pre-navigation review sheet" /><br />
      <strong>1. Token-2022 Review</strong><br />
      <sub>Pre-navigation sheet for PayPal USD (<code>2b1kV6...u24GXo</code>) surfacing Market data, active Mint/Freeze/Permanent Delegate flags, and CoinGecko attribution.</sub>
    </td>
    <td width="25%" valign="top">
      <img src="docs/screenshots/02-scan-bonk-review.jpg" alt="Scan tab with Bonk SPL token inspection sheet" /><br />
      <strong>2. Scan &amp; Manual Check</strong><br />
      <sub>CameraX QR scanner and manual mint check showing Bonk (<code>SPL</code>) with revoked mint/freeze authorities, 0% transfer fee, and 40.3% top-10 concentration.</sub>
    </td>
    <td width="25%" valign="top">
      <img src="docs/screenshots/03-history-activity.jpg" alt="Local History tab showing Mainnet and Devnet inspections" /><br />
      <strong>3. Local History</strong><br />
      <sub>On-device inspection log filterable by <code>All</code>, <code>Devnet</code>, and <code>Mainnet</code>, with direct Solana Explorer links.</sub>
    </td>
    <td width="25%" valign="top">
      <img src="docs/screenshots/04-wallet-phantom-sgt-skr.jpg" alt="Wallet tab connected to Phantom showing SGT, SKR, and Wallet Exposure" /><br />
      <strong>4. Wallet, SGT &amp; Exposure</strong><br />
      <sub>MWA 2.0 session (<code>Phantom</code>), Seeker Genesis Token check, SKR balance, Mainnet/Devnet switch, portfolio USD exposure, and delegate review.</sub>
    </td>
  </tr>
</table>

---

## Key Capabilities

- **Android Default Browser (`ROLE_BROWSER`) & Custom Tabs Handler:** Declares generic `http`/`https` handling on `BrowserRouterActivity`, `CATEGORY_APP_BROWSER` on `MainActivity`, and `GatolanaCustomTabsService`. External suspicious, blocklisted, Solana Pay, Squads, or token links open cleanly in a translucent `GateActivity` bottom sheet without hiding the app stack; regular websites load straight into Gatolana Browser.
- **12-Platform Pre-Navigation & SPA Token Inspection:** `UnifiedUrlRouter` classifies links identically across external intents, Share sheets (`ACTION_SEND`), text selection (`ACTION_PROCESS_TEXT`), address bar input, WebView navigation, and SPA client-side route transitions for **Pump.fun**, **Solscan**, **DexScreener**, **Jupiter (`jup.ag`)**, **Birdeye**, **GeckoTerminal**, **GMGN**, **Raydium**, **RugCheck**, **Solana Explorer**, **Axiom**, and **Photon**. Solscan `/account/<ADDRESS>` checks on-chain program ownership (`Tokenkeg...` / `TokenzQd...`) so non-mint wallet addresses are never mislabeled as tokens.
- **Embedded Web3 Browser Firewall:** Injects Wallet Standard (`Gatolana`) and `window.solana` at `document_start` inside `ProtectedBrowserScreen`. Routes `signTransaction`, `signAllTransactions`, `signAndSendTransaction`, and `signMessage` through on-device instruction decoding, counterparty classification, and economic impact simulation before handing off to MWA 2.0.
- **Fake Token & Address Poisoning Detection (`FakeTokenDetector` + `AddressSafetyAnalyzer`):** Runs an offline canonical Solana mint registry (`USDC`, `USDT`, `SOL`, `JUP`, `BONK`, `WIF`, `PYUSD`, `SKR`, `JLP`, etc.) with zero-width character stripping and Cyrillic/Greek homoglyph normalization across Link Review, QR Scan, and Transaction Review. Flags counterfeit assets with explicit `Token identity mismatch` (`Expected mint` vs. `Received mint`) paired with CoinGecko pool liquidity and pool age, and warns on lookalike recipient addresses sharing prefix/suffix characters.
- **CoinGecko Economic Impact, Thin Liquidity & Market Honesty (`TransactionEconomicImpactAnalyzer`):** Uses CoinGecko Pro & GeckoTerminal Solana market data directly inside pre-sign decisions—calculating `Estimated value change`, USD `Balance exposed` for SPL `Approve` / `SetAuthority` permissions (`min(allowance, walletBalance) * priceUsd`), `Pool liquidity`, `Pool age`, `24h volume`, and `Top 10 holders`, while flagging thin pool liquidity / high price impact (`sendUsd / poolLiquidityUsd`). Missing prices always display `Reference price unavailable` (never coerced to `$0.00`), and CoinGecko tracking is never presented as a safety endorsement.
- **CameraX QR Code Scanner & Manual Verification (`Scan` tab):** Uses CameraX + ZXing to decode on the first frame (with manual paste fallback) and directly inspect **4 payload types**: Solana SPL/Token-2022 mints, 12-platform token URLs, **Solana Pay URIs** (`solana:...`), and **Squads v4 proposal URIs** — reading on-chain state before showing review details.
- **Simulated Examples & Live Devnet dApp (`Settings -> Devnet test mode -> Devnet verification`):** Ships **7 interactive verification scenarios** so judges and users can test every risk sheet safely without risking funds:
  - **6 Read-Only Simulated Examples (wallet signing disabled):**
    1. *Phishing domain* (`jupiter-rewards.example` lookalike flagged before loading)
    2. *Suspicious connection* (unverified lookalike `connect()` request)
    3. *Blind signature* (opaque binary hex payload and SIWS domain mismatch)
    4. *Unlimited approval* (SPL `Approve u64::MAX` on USDC exposing `$4,820.00` priced via CoinGecko)
    5. *Fake token & address poisoning* (spoofed USDC mint `7xK9...mP28` vs `EPjF...Dt1v` and lookalike recipient)
    6. *Token-2022 risky permissions* (active Permanent Delegate and Freeze Authority)
  - **Scenario 7 (Live Devnet MWA Transaction):** Opens local `demo_dapp.html` inside Gatolana Browser for a real `0.0001 SOL` Devnet self-transfer signed via MWA.
- **Squads v4 Multisig Co-Signer (`Wallet -> Squads Co-Signer`):** Independent on-chain Squads v4 proposal review (`Proposal #N`, multisig threshold and state, decoded vault instructions) with **Approve & Execute**, **Execute Proposal**, and **Reject** actions signed non-custodially via MWA 2.0, plus one-tap **Start Devnet session** (`/v1/demo/session`) to provision a live Devnet Squads vault and active proposals for end-to-end testing.
- **Seeker Ecosystem Integration (SGT + SKR):**
  - Verifies official **Seeker Genesis Token** (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`) ownership with four explicit states (`Verified SGT`, `No SGT found`, `Network mismatch`, `Rpc unavailable`). Does **not** fabricate hardware attestation over RPC (`Hardware origin: Not verifiable via RPC`).
  - Tracks official **SKR** (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`) balance, alerts on counterfeit SKR lookalike mints, and scans active SPL/Token-2022 spender delegates across wallet holdings with one-tap `Revoke` transaction building.

---

## Judge Testing Guide (Install APK & Test on Device)

1. **Install Signed Release APK (`v2.2.0`):** Download `gatolana-release.apk` (`2.82 MB`, universal `arm64-v8a` + `x86_64`) from [GitHub Releases](https://github.com/HEVANlamo/gatolana/releases/tag/v2.2.0) (SHA-256 `2ed3e87df7a2a5a523240782922fd2c2a168662853610e66604f52131019e45b`, signer cert `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`).
2. **Set Gatolana as Default Browser:** Open Gatolana -> tap **Set as default browser** at the top of the `Browser` tab (or set in Android Settings -> Default apps -> Browser app).
3. **Test External Link Interception (from Notes, Email, or Browser):**
   - **Phishing Warning Sheet:** `https://seeker-claim-airdrop.example/claim` -> opens warning sheet over the calling app; tap **Go back** to return directly.
   - **Pre-Navigation Token-2022 Sheet:** `https://solscan.io/token/2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo` (PayPal USD) -> inspects `Token-2022` permissions (`Mint authority`, `Freeze authority`, `Permanent delegate`) before **Continue to website**.
   - **Normal Website:** `https://www.bbc.com` -> opens directly inside Gatolana Browser with zero interstitial prompts.
4. **Test Scan (QR Code & Manual Check):** Open the **Scan** tab -> scan a QR code or paste Bonk (`DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263`), a Solana Pay URI (`solana:...`), or a Squads proposal URI to inspect authorities, concentration, and market depth.
5. **Test 6 Read-Only Simulated Examples + Live Devnet dApp:** Open **Settings -> Devnet test mode** -> **Devnet verification** to trigger Scenarios 1–6 (phishing, suspicious connect, blind signature, unlimited approval, fake token poisoning, Token-2022 permissions) and Scenario 7 (`demo_dapp.html` live `0.0001 SOL` Devnet transfer).
6. **Test Wallet (MWA 2.0), SGT/SKR Exposure & Squads v4 Co-Signer:** Open **Wallet** -> tap **Connect wallet** (`Phantom`, `Solflare`, `Backpack`, or `FakeWallet`) to inspect **Seeker Genesis Token**, **SKR balance**, and **Wallet exposure** (`Review permissions`), then open **Squads Co-Signer -> Start Devnet session** to inspect and sign real on-chain Squads v4 proposals (**Approve & Execute** / **Reject**).

### Live Mainnet Test Links for Judges

Paste or open any of these real Mainnet URLs in Gatolana (or tap them externally with Gatolana set as Default Browser) to verify different on-chain and CoinGecko risk profiles:

| Test Purpose | Token / Pool | Live URL | Expected Review Output |
|---|---|---|---|
| **Clean Blue-Chip Control (SPL)** | `JUP` (`JUPyiw...DvCN`) | https://solscan.io/token/JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN | Live CoinGecko price & deep liquidity, mature pool, Mint/Freeze revoked, `0` risky authorities |
| **Token-2022 Permanent Delegate** | `PYUSD` (`2b1kV6...4GXo`) | https://solscan.io/token/2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo | Token-2022, `Mint authority: Active`, `Freeze authority: Active`, **Permanent delegate active** |
| **Token-2022 Transfer Fee** | `BERN` (`CKfats...MCWxo`) | https://solscan.io/token/CKfatsPMUf8SkiURsDXs7eK6GWb4Jsd6UDbs7twMCWxo | Token-2022 **Transfer fee (2.69%)** decoded directly from on-chain mint TLV |
| **Thin-Liquidity Pump.fun Launch** | `greg` (`3xUNcw...pump`) | https://pump.fun/coin/3xUNcwviqRYzWoBuSsgRf5g6sKppnYTKPYTJi9owpump | Thin pool liquidity & low 24h volume surfaced via CoinGecko Pro + Token-2022 check |
| **DEX Pool URL Resolution** | Orca `SOL/USDC` (`Czfq3x...44zE`) | https://dexscreener.com/solana/Czfq3xZZDmsdGdUyrNLtRhGc47cXcZtLG4crryfu44zE | Worker resolves pool address to underlying Solana token via CoinGecko Pro |
| **Vanity / Non-Canonical USDC Mint** | `USDC2y...yqeB` | https://solscan.io/token/USDC2yom19PGXYCNYSbj7K5je9shQLQ7wfDkcdXyqeB | Vanity `USDC...` address differing from canonical USDC mint (`EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v`) |
| **Controlled Phishing Fixture (RFC 2606)** | Lookalike domain | `https://jupiter-rewards.example/claim-airdrop` | Local `SUSPICIOUS` domain sheet (*"This domain resembles jup.ag"*) before page load |

---

## Architecture & Repository Layout

```text
External App (Gmail / Telegram / X / Notes / QR / Share Sheet)
   │
   ▼  ACTION_VIEW / CustomTabsService / ACTION_SEND / ACTION_PROCESS_TEXT
[ BrowserRouterActivity / GateActivity (Android Kotlin + Jetpack Compose) ]
   │
   ├── 1. Local URL & Heuristic Check (UnifiedUrlRouter + LocalDomainAnalyzer)
   ├── 2. Hostname-Only Domain Check ─► GET /v1/guard/domain?host=<bare-host>
   ├── 3. Token & Market Inspection  ─► GET /v1/review/token/:mint + Solana RPC
   ├── 4. Embedded WebView Firewall  ─► Wallet Standard / window.solana Bridge
   │                                    └─ Local TX Decoder + Simulation
   └── 5. Non-Custodial Signing      ─► MWA 2.0 / Seeker Connect (External Wallet)

Cloudflare Worker Backend (Hono TypeScript @ gatolana-worker.hiehie3829.workers.dev)
   ├── /v1/guard/*      Hostname-only domain verification & address identity check
   ├── /v1/market/*     CoinGecko Pro & GeckoTerminal token/pool market proxy
   ├── /v1/review/*     Token review, Squads v4 proposal parser & unsigned transaction builder
   ├── /v1/seeker/*     SGT (`GT22s...99Te`), SKR balance & SPL delegate inspection
   ├── /v1/demo/*       Deterministic Devnet Vault & proposal demo session
   └── /.well-known/*   Android App Links (`assetlinks.json`), /health, /privacy, /terms
```

| Path | Description |
|---|---|
| `app/` | Native Android Kotlin + Jetpack Compose client (`minSdk 26`, `targetSdk 35`, `versionCode 4`, `versionName 2.2.0`) |
| `worker/` | Cloudflare Workers Hono TypeScript API proxying CoinGecko Pro & Helius/Solana RPC |
| `docs/` | API contracts (`API_CONTRACT.md`), design records, and real device screenshots (`docs/screenshots/`) |
| `scripts/` | CI security & quality guards (`verify-apk-no-secrets.mjs`, `verify-ui-no-ai-copy.mjs`, `generate-test-vectors.mjs`) |
| `.github/workflows/` | Automated GitHub Actions CI (`ci.yml`): Worker typecheck/tests, Android unit tests, `lintDebug`, APK signing & secret scan |
| `dapp-store/` | Solana dApp Store publishing configuration & metadata |

---

## Privacy & Security Guarantees

- **Non-Custodial by Architecture:** Gatolana never creates, imports, or accesses seed phrases or private keys. Every signature occurs inside the user's installed external MWA wallet.
- **Hostname-Only Backend Domain Checks:** Full URLs, query parameters, referral codes, and paths stay on-device. Sending a full URL to `/v1/guard/domain` returns `HTTP 400 PRIVACY_HOST_ONLY`.
- **Minimal Android Permissions:** Requests only `INTERNET`, `CAMERA` (for explicit user-initiated QR scanning), and `ACCESS_NETWORK_STATE`. Zero `AccessibilityService`, zero `SYSTEM_ALERT_WINDOW` screen overlays, and zero background clipboard polling.
- **Zero Embedded API Keys:** CoinGecko Pro and Helius RPC keys reside exclusively as encrypted Cloudflare Worker secrets and are verified absent from source code and compiled APKs on every CI run.

---

## Build, Test & Verify Locally

### Prerequisites
- JDK 17 (Temurin recommended), Android SDK (`compileSdk 37`, `targetSdk 35`, `minSdk 26`)
- Node.js 22+ & npm
- Environment variable reference: see [`.env.example`](.env.example) (all API keys and signing secrets remain outside Git)

### 1. Cloudflare Worker (TypeScript, Typecheck & Unit Tests)
```bash
cd worker
npm ci
npm run typecheck
npm test
```

### 2. Repo Copy & Secret Audit
```bash
node scripts/verify-ui-no-ai-copy.mjs
node scripts/verify-apk-no-secrets.mjs --repo-only
```

### 3. Android Unit Tests, Lint & Debug APK
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug --stacktrace
node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/debug
```

### 4. Signed Release APK (Requires Keystore Outside Repo)
```bash
# Source your external keystore config outside Git, then assemble universal release APK:
./gradlew assembleRelease -PenableAbiSplits=false --stacktrace
```

### 5. Live Worker Verification
```bash
# Health check
curl -fsSL "https://gatolana-worker.hiehie3829.workers.dev/health"

# Bare-hostname multi-signal check (HTTP 200 SUSPICIOUS)
curl -fsSL "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=seeker-claim-airdrop.example"

# Full URL privacy rejection (HTTP 400 PRIVACY_HOST_ONLY)
curl -i "https://gatolana-worker.hiehie3829.workers.dev/v1/guard/domain?host=https://jup.ag/swap?ref=1"
```

---

## Honest Compatibility & Known Limitations

| Area | Current Behavior & Notes |
|---|---|
| **Android Default Browser (`ROLE_BROWSER`)** | Intercepts external links cleanly across Notes, email clients configured to open external links (e.g., Gmail with *Open web links in Gmail* disabled), SMS, and share sheets (`Share -> Gatolana`). Apps that force their own built-in WebView/Custom Tab (e.g., Telegram/Discord in-app browser) route through Gatolana via **Open in browser** or **Share**. |
| **Wallets (MWA 2.0)** | Tested live with **Phantom** (`app.phantom`) on Mainnet & **FakeWallet** (`com.solana.mobilewalletadapter.fakewallet`) on Devnet (`Squads v4` execute/reject transactions). Built against MWA 2.0 & Seeker Connect standards for **Solflare**, **Backpack**, and **Seed Vault**. |
| **Hardware Attestation** | RPC queries can verify on-chain Seeker Genesis Token ownership (`GT22s...99Te`), whereas device hardware attestation is intentionally marked `Not verifiable via RPC` in the Wallet UI. |

---

## Attribution & License

- Token market data, prices, 24h volume, and DEX pool liquidity are provided by [CoinGecko](https://www.coingecko.com).
- Released under the [MIT License](LICENSE).

**Disclaimer:** Gatolana surfaces on-chain token authorities, domain heuristics, market metrics, and decoded transaction impact to assist user verification. Always verify recipients and amounts inside your wallet before signing.
