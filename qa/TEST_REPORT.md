# Gatolana — Autonomous Android QA & Verification Report

**Date:** 2026-12-15 (UTC+7)
**App:** Gatolana (`app.gatolana.mobile`, `v2.0.0`, `versionCode=2`, `targetSdk=35`)
**Repository Base Commit:** `3c1ab8f50f9d` + local QA repairs
**Test Device:** Android Emulator `emulator-5554` (`sdk_gphone64_x86_64`, Android 16 / API 36, `x86_64`, physical `1080x2400 @ 420dpi`)
**Backend:** `https://gatolana-worker.hiehie3829.workers.dev` (`marketDataTier: "pro"`, `demoProposerConfigured: true`, active RPC: `devnet.helius-rpc.com`)

---

## 1. Build, Automated Tests & Security Scan

| Check | Result | Details |
|---|---|---|
| Kotlin Unit Tests (`./gradlew testDebugUnitTest`) | **PASS** | **69 / 69 passed** (0 failed, 0 skipped) across 12 test suites |
| Android Lint (`./gradlew lintDebug`) | **PASS** | **0 errors**, 0 warnings (60 info/note items) |
| Worker Vitest (`npm test`) | **PASS** | **56 / 56 passed** across 4 test files (`proposalService`, `demoVault`, `marketDataProvider`, `health`) |
| Worker TypeScript (`npx tsc --noEmit`) | **PASS** | Exit code 0 |
| Debug APK Build (`assembleDebug`) | **PASS** | `app-universal-debug.apk` (21.71 MB), `app-arm64-v8a-debug.apk` (21.49 MB), `app-x86_64-debug.apk` (21.50 MB) |
| Release APK Build (`assembleRelease`, R8 + shrinkResources) | **PASS** | `app-universal-release-unsigned.apk` (2.90 MB), `app-arm64-v8a-release-unsigned.apk` (2.68 MB), `app-x86_64-release-unsigned.apk` (2.69 MB) |
| Secret Scanner (`verify-apk-no-secrets.mjs --require-apk`) | **PASS** | **0 secrets matched** (scanned 151 repo files, 3 release APKs / 1,149 entries & 3 debug APKs / 1,605 entries) |

### APK Checksums (SHA-256)
- `app-universal-debug.apk` (`21.71 MB`): `32ec8244e7e9ed0299717dcb794b643b3d00a78c81a5af580588a6c4c9491fa2`
- `app-arm64-v8a-debug.apk` (`21.49 MB`): `33d5305ba7365e2df132f1dc09760b77d5c6d8b181a9d70df32248eb42820484`
- `app-x86_64-debug.apk` (`21.50 MB`): `479bf5a94e1c24f101a049c3bbeae7d02de1da5585946e30e5ca9c09263df33f`
- `app-universal-release-unsigned.apk` (`2.90 MB`): `2a8654cc602c9eba481b03334a289a89a16d55ae78ba63ff0918a70d0648cd48`
- `app-arm64-v8a-release-unsigned.apk` (`2.68 MB`): `cfcbe6afc30e88331fdf65fb9106e5da4ec3f325843ca9b03ac33baa3099769c`
- `app-x86_64-release-unsigned.apk` (`2.69 MB`): `af80963afccdd460febac268933f5ed5678439dbe3523e6ece9a02f2f166c363`

---

## 2. Feature Acceptance Matrix

| Feature / Flow | Status | Evidence |
|---|---|---|
| App launch, navigation, edge-to-edge WindowInsets | **PASS** | `screenshots/after/01_home_top.png` (zero overlap with status/nav bars) |
| Responsive layout (`320dp`, `360dp`, `393dp + 1.3x font`, `411dp`) | **PASS** | `screenshots/after/11_responsive_320dp_home.png`, `12_responsive_360dp_home.png`, `13_responsive_393dp_font130.png` |
| Button contrast & SunlitTheme typography | **PASS** | Fixed black-on-blue text across `New Devnet demo` and `Approve & Execute` (`04_home_demo_ready.png`, `05_proposal_a_top.png`, `08_proposal_b_top.png`) |
| Product copy cleanup (zero AI marketing copy / jargon) | **PASS** | Verified via code audit + live screenshots across Home, Review, History, Gate sheets |
| Mainnet Token Review (SOL, USDC, JUP, BONK, PYUSD, Unlisted) | **PASS** | Live CoinGecko Pro API verified; unlisted mint returns `Reference price unavailable` (never `$0.00`) |
| Token-2022 PermanentDelegate detection (PYUSD) | **PASS** | `screenshots/before/18_token2022_pyusd_gate.png` flags `Permanent delegate active` |
| External Link Gate (`ACTION_VIEW` — 6 domains via ADB intent) | **PASS** | Verified `pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com` (`before/09..14`) |
| `ACTION_SEND` & `ACTION_PROCESS_TEXT` fallbacks | **PASS** | `screenshots/before/15_action_send_jup.png`, `16_action_process_text_sol.png` |
| `solana:` Payment Request URI review | **PASS** | `screenshots/before/17_solana_uri_transfer.png` (`Send 0.05 SOL`, `~$2.74`, `Cancel` / `Continue to wallet`) |
| Live MWA Connect (FakeWallet) | **PASS** | Connected fresh wallet `HVnLimdLsh3nKmzGvBYsby6ZdXwsE5DtaVNABwvQVvhP` (`after/02`, `after/03`) |
| Hardware Origin neutral UI (`Not verifiable via RPC`) | **PASS** | `screenshots/after/03_wallet_signing_key_expanded.png` (neutral gray, not warning) |
| Devnet Squads v4 Demo Session Provisioning (Helius RPC) | **PASS** | Reached `Ready` with 0 RPC failovers (`after/04_home_demo_ready.png`) |
| Proposal A Review (`Transfer & spender approval`) + On-Chain Reject | **PASS** | Confirmed Devnet tx `2Vo5kW...bzptCu` (`after/05`, `after/06`, `after/07`) |
| Proposal B Review (`Send 0.05 SOL`) + On-Chain Approve & Execute | **PASS** | Confirmed Devnet tx `fQsZTb...HNunfb` (`after/08`, `after/09`) |
| Error Recovery (`Try Again` after transient RPC error) | **PASS** | Recovered cleanly from transient emulator DNS error to `Confirmed on-chain` (`after/07`) |
| Technical Details Screen (full PDAs, permissions, JSON) | **PASS** | `screenshots/after/10_technical_after.png` |
| Live Camera QR decode with physical camera target | **BLOCKED** | Virtual emulator camera lacks physical QR target; QR scanner flow & parser tested via unit tests (`GateIntentParserTest` 12/12) & intent dispatch |
| Third-party wallets (Phantom / Solflare / Backpack / Seed Vault) | **NOT TESTED** | Not installed on test emulator; MWA registry verified via unit tests (`UniversalWalletAndVerificationTest` 10/10) |
| Release Keystore signing & Phantom Digital Asset Links verify | **BLOCKED** | Release keystore is not stored on local QA host; unsigned release APK verified with R8 |
| Maestro CLI live execution | **NOT TESTED** | Maestro CLI not installed on host; 9 regression flows created in `.maestro/` |

---

## 3. Evidence Paths
- Before screenshots (19 files): `qa/screenshots/before/`
- After screenshots (13 files): `qa/screenshots/after/`
- Screen recording: `qa/recordings/gatolana_e2e_demo.mp4`
- Logcat snapshots: `qa/logs/logcat_before.txt`, `qa/logs/logcat_after.txt`
- Maestro regression suite (9 flows): `.maestro/01-launch.yaml` through `.maestro/09-error-recovery.yaml`
