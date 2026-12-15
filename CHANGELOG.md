# Changelog

All notable changes to **Gatolana** (`app.gatolana.mobile` & `gatolana-worker`) are documented in this file.

---

## [2.2.0] — Consumer Production Release (`versionCode = 4`, Stage 2 VPS Gate Passed; Device QA Pending)

### Added
- **Android Default Browser (`ROLE_BROWSER`) & Custom Tabs (`WS-1`):**
  - `BrowserRouterActivity` with generic `http`/`https` `ACTION_VIEW` filters, `CATEGORY_APP_BROWSER` on `MainActivity`, `DefaultBrowserManager` (dynamic external browser discovery excluding `app.gatolana.mobile` + anti-loop handoff), and minimal honest `GatolanaCustomTabsService` (`androidx.browser:browser`).
  - Option A regular website default (**Open in external browser**, silent handoff) alongside user-selectable **Open inside Gatolana** in **Settings**.
- **Unified URL Classification & Pre-Nav / SPA Token Review (`WS-2`):**
  - `UnifiedUrlRouter` single source of truth shared across all entry points with strict precedence (`BLOCKLISTED > SUSPICIOUS > TOKEN_LINK / POOL_LINK > KNOWN_DOMAIN > NORMAL / UNKNOWN`).
  - Expanded 12-platform token & account parsing: `pump.fun/<MINT>`, `pump.fun/<prefix>/coin/<MINT>`, `www.solscan.io`, and account-type-aware `solscan.io/account/<ADDRESS>` (verifying on-chain owner before labeling as a token mint).
  - Pre-navigation + Next.js SPA token link popup inside `ProtectedBrowserScreen` with exact-once `Continue to website` deduplication.
- **Consumer Browser-First Navigation & Settings (`WS-3`):**
  - 4-tab bottom navigation (`Browser` default | `Scan` | `History` | `Wallet`) + top-right `SettingsScreen` (Default browser status, Regular websites picker, Third-party app links guidance, Save/Clear history, Network selector, and secondary `Devnet test mode`).
  - Dedicated `ScanScreen`, `WalletScreen`, and immediate QR decode -> expanded `TokenResultSheet` flow (`WS-4`).
- **Seeker Integration — SKR Exposure & 4-State SGT (`WS-5`):**
  - Official SKR (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals) balance, CoinGecko USD valuation, delegated exposure (`min(delegatedAmount, balance) * usdPrice`), SPL `Revoke`, counterfeit SKR mismatch, and multi-signal Seeker/SKR phishing detection.
  - 4-state Mainnet SGT display (`Verified`, `No SGT found`, `Unable to verify`, `Mainnet data unavailable`) for Group `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te` with neutral `Hardware origin: Not verifiable via RPC`.
- **Worker Guard Alignment & Persistent Docs (`WS-5` / `WS-6`):**
  - Aligned `worker/src/services/domainGuard.ts` with Android `LocalDomainAnalyzer`: multi-signal Seeker/SKR claim/airdrop detection (`seeker-claim-airdrop.example` -> `SUSPICIOUS`, single-word hosts like `job-seeker.example` and `airdrop-guide.example` remain `UNKNOWN`), `www.` normalization, `drainer-demo.example` blocklist parity, and preserved `400 PRIVACY_HOST_ONLY`. Verified via `npm run typecheck && npm test` (`5` files, `79` tests passed).
  - Updated `dapp-store/config.yaml` (`version: "2.2.0"`, `versionCode = 4`, zero banned AI copy), `README.md`, and created persistent root docs (`PROJECT_CONTEXT.md`, `CURRENT_TASKS.md`, `KNOWN_BUGS.md`, `DECISIONS.md`, `CHANGELOG.md`).
  - Documented deferred **P2 Optional SGT Community Reports** honestly as `Research / Post-P1 (Not shipped in v2.2.0)`.

### Changed
- Removed hackathon demo clutter (`Try demo ->`, top-right `Demos` pill, `Demo dApp` Home shortcut) from the production Browser Home screen.
- Audited user-facing copy against all 11 banned AI marketing terms (`scripts/verify-ui-no-ai-copy.mjs`).

### Verified (Stage 2 VPS Gate)
- **Android Unit Tests:** `21` suites, `143` tests passed (`0` failures, `0` errors, `0` skipped) via `./gradlew testDebugUnitTest processReleaseManifest`.
- **Merged Release Manifest:** Verified `versionCode = 4`, `versionName = 2.2.0`, `ROLE_BROWSER` filters on `BrowserRouterActivity`, `CATEGORY_APP_BROWSER` + `Theme.Gatolana.Starting` solely on `MainActivity`, `GatolanaCustomTabsService`, and explicit `exported` flags across `arm64-v8a`, `x86_64`, and `universal`.
- **Worker Typecheck, Tests & Live Deploy:** `5` files, `79` Vitest tests passed; deployed live (`be9edfe5-1245-435f-8229-493fa2dcc8aa`) and verified live `/health` + `/v1/guard/domain?host=seeker-claim-airdrop.example`.
- **Copy & Repo Secret Audits:** `PASS: 0 forbidden AI copy words found.` and `PASS: 0 secrets matched` across `197` repo files.
- **CI Offload & Device QA:** `lintDebug`, `assembleDebug`, and signed `assembleRelease` APK builds run in GitHub Actions (`.github/workflows/ci.yml`); interactive Windows `emulator-5554` GUI QA (`TEST 01..18`) remains `PENDING_DEVICE_QA`.

### Preserved
- "The Gate" brand identity & vector icons (`f08a3be`), `GatolanaLaunchOverlay` / `LaunchIntroPolicy`, button contrast fixes (`049acf2`), edge-to-edge `WindowInsets.safeDrawing` & `64.dp` bottom bar (`3c1ab8f`), and Helius RPC failover (`a49f821`).

---

## [2.1.0] — "The Gate" (`versionCode = 3`, commit `f08a3be`)

- Shipped 4 Core Pillars (Link Review, Signature Review, Transaction Economic Impact + Fake Token Detection, Wallet Exposure + SPL Revoke).
- Added native-first Web3 browser (`ProtectedBrowserScreen`, single-method `BrowserFirewallBridge`, `demo_dapp.html` via `WebViewAssetLoader`).
- Added Worker `/v1/guard/*` hostname-only guard (`400 PRIVACY_HOST_ONLY`) and live `/favicon.png` matching "The Gate" brand mark (`e2ca7262-6ec6-49b4-9db0-01eae381a3ec`).
- Added "The Gate" SVG/Adaptive/Monochrome icons and native Compose `GatolanaLaunchOverlay` (`LaunchIntroPolicy`).
- Verified `119` Android unit tests, `77` Worker Vitest tests, `0` forbidden AI copy words, `0` secrets matched, and signed ABI-split Release APKs.

---

## [2.0.0] — Wallet-Agnostic V2 & Emulator QA (`049acf2`, `3c1ab8f`, `a49f821`, `651e07a`)

- Switched Worker RPC pool to Helius secret RPC URLs with immediate HTTP `429` failover (`a49f821`).
- Fixed edge-to-edge `WindowInsets`, `64.dp` bottom navigation, `GateActivity` status-bar padding (`3c1ab8f`), and button contrast (`049acf2`).
- Verified FakeWallet MWA 2.0 Devnet Squads v4 Proposal A Reject and Proposal B Approve & Execute on `emulator-5554` (`qa/DEVNET_EVIDENCE.md`).
- Added scoped 6-domain `ACTION_VIEW` link review, `ACTION_SEND`, `ACTION_PROCESS_TEXT`, and CoinGecko Pro market quality enrichment.

---

## [1.0.0] — Initial Pure Kotlin + Worker Scaffold (`44fc89b`, `80bfacf`, `25aea28`, `f77430b`)

- Pure Kotlin Solana wire decoders (Legacy/v0 + ALT), SPL/Token-2022 TLV inspector, Squads v4 account decoders, deterministic binary test vectors, Cloudflare Worker proxy + Desktop QR Web App, and signed release keystore configuration outside Git.
