# Gatolana — Current Tasks (v2.2.0 Consumer Production Release)

## Stage 1 — Parallel Workstreams (VPS Implementation)

- [x] **WS-5 / WS-6 Worker Guard Alignment (`worker/src/services/domainGuard.ts`, `worker/test/guard.test.ts`):** Aligned `/v1/guard/domain` with Android `LocalDomainAnalyzer` (multi-signal Seeker/SKR claim/airdrop detection without single-word false positives, `www.` normalization across known/suspicious/blocklisted/unknown hosts, `drainer-demo.example` blocklist parity, and `400 PRIVACY_HOST_ONLY` preservation). Verified `cd worker && npm run typecheck && npm test` (`5` files, `79` tests passed).
- [x] **WS-6 dApp Store Config & Persistent Docs:** Updated `dapp-store/config.yaml` (`version: "2.2.0"`, `versionCode = 4`, zero banned AI copy, clean `Settings -> Devnet test mode` testing instructions), `README.md`, `PROJECT_CONTEXT.md`, `CURRENT_TASKS.md`, `KNOWN_BUGS.md`, `DECISIONS.md`, and `CHANGELOG.md`.
- [x] **Stage 1 Android Workstreams (WS-1..WS-5 parallel agents):** Completed `ROLE_BROWSER` + `BrowserRouterActivity` + `GatolanaCustomTabsService`, `UnifiedUrlRouter` + Pre-Nav/SPA token popup, Consumer Browser Home + 4-tab refactor + `SettingsScreen`, Copy/Layout audit + Immediate QR sheet, and SKR/SGT Wallet integration.

---

## Stage 2 — Unified VPS Build, Audit & Deploy Gate

- [x] Cross-agent integration & SPA route wiring (`MainActivity.kt`, `AppViewModel.kt`, `IndependentVerificationGateAndWalletManagerTest.kt`).
- [x] Run `node scripts/verify-ui-no-ai-copy.mjs` -> confirmed `PASS: 0 forbidden AI copy words found.`
- [x] Run `cd worker && npm run typecheck && npm test` (`5` files, `79` tests passed) and deployed updated Worker (`be9edfe5-1245-435f-8229-493fa2dcc8aa`) with live HTTP verification on `/health` and `/v1/guard/domain?host=seeker-claim-airdrop.example`.
- [x] Run fast VPS Gradle gate (`./gradlew testDebugUnitTest processReleaseManifest --stacktrace`) -> **PASS** (`21` suites, `143` Android unit tests, `0` failures).
- [x] Inspect merged release manifests (`app/build/intermediates/merged_manifests/release/processReleaseManifest/{arm64-v8a,x86_64,universal}/AndroidManifest.xml`) for `ROLE_BROWSER` filters, `CATEGORY_APP_BROWSER`, `CustomTabsService`, explicit `exported` flags, and `Theme.Gatolana.Starting` solely on `MainActivity`.
- [x] Run repo-only secret audit (`node scripts/verify-apk-no-secrets.mjs --repo-only`) -> confirmed `PASS: 0 secrets matched (scanned 197 repo files)`.
- [ ] **GitHub Actions CI (`.github/workflows/ci.yml`):** Automatically builds `lintDebug`, `assembleDebug`, and signed ABI-split + universal `assembleRelease` APKs, verifies `apksigner`, and runs `--require-apk` secret audit on push to `origin/main`.

---

## Stage 3 — Windows `emulator-5554` Interactive Device QA (`TEST 01..18`)

All interactive GUI tests below remain **`PENDING_DEVICE_QA`** until executed on Windows `emulator-5554` (Android 16 / API 36, `x86_64`, `FakeWallet`, `app.phantom`) with the verified v2.2.0 APKs downloaded from `/srv/workspace/reports/gatolana/`:

| Test ID | Scenario | Status |
|---|---|---|
| `TEST 01` | Cold launch "The Gate" animation (`GatolanaLaunchOverlay`), consumer Browser Home (zero `Try demo` / `Demos` clutter), 4-tab bar (`Browser` \| `Scan` \| `History` \| `Wallet`) | `PENDING_DEVICE_QA` |
| `TEST 02` | `Settings -> Default browser`: request & hold Android `ROLE_BROWSER`, verify `adb shell cmd role get-role-holders android.app.role.BROWSER` includes `app.gatolana.mobile` | `PENDING_DEVICE_QA` |
| `TEST 03` | External regular Web2 link (`https://example.org` / news / YouTube) with **Option A (Open in external browser)** -> silent handoff to selected external browser, zero popup, zero loop | `PENDING_DEVICE_QA` |
| `TEST 04` | Switch **Regular websites** setting to **Open inside Gatolana** -> regular Web2 link opens cleanly in Gatolana WebView with zero warning prompt | `PENDING_DEVICE_QA` |
| `TEST 05` | External phishing link from **Gmail ("Open web links in Gmail" OFF)** (`https://jupiter-rewards.example/claim-airdrop`) -> immediate translucent `GateActivity` warning sheet (`Go back` returns to Gmail) | `PENDING_DEVICE_QA` |
| `TEST 06` | External phishing / token link from **Gmail ("Open web links in Gmail" ON)** -> record empirical Custom Tabs behavior honestly in Browser Compatibility Matrix | `PENDING_DEVICE_QA` |
| `TEST 07` | External link routing from **Telegram**, **X**, and **Discord** (in-app browser vs **Open in browser** vs **Share -> Gatolana**) -> record observed behavior in Compatibility Matrix | `PENDING_DEVICE_QA` |
| `TEST 08` | Blocklisted domain (`https://drainer-demo.example`) -> `BLOCKLISTED` warning sheet with `Go back` primary action and no `Continue anyway` bypass | `PENDING_DEVICE_QA` |
| `TEST 09` | Multi-signal Seeker/SKR phishing lure (`https://seeker-claim-airdrop.example`) -> `SUSPICIOUS` warning sheet; benign single-word host (`https://job-seeker.example`) -> quiet `NORMAL` handoff | `PENDING_DEVICE_QA` |
| `TEST 10` | `pump.fun` token link (`/coin/<MINT>`, `/<prefix>/coin/<MINT>`, `/<MINT>`) via address bar, external intent, and Next.js SPA tap -> immediate `TokenResultSheet` popup; `Go back` cancels/navigates back; `Continue to website` loads exact-once without duplicate popup | `PENDING_DEVICE_QA` |
| `TEST 11` | `solscan.io` / `www.solscan.io` `/token/<MINT>` (with `?cluster=devnet` preservation) -> `TokenResultSheet` popup with accurate CoinGecko reference price / `Reference price unavailable` | `PENDING_DEVICE_QA` |
| `TEST 12` | `solscan.io/account/<ADDRESS>` for a **token mint** vs an **ordinary wallet/program address** -> mint shows token review; wallet shows honest `Wallet / non-mint account` notice (never mislabeled as token mint) | `PENDING_DEVICE_QA` |
| `TEST 13` | `Scan` tab immediate QR decode -> CameraX stops on first frame and opens expanded `TokenResultSheet` / review sheet immediately without scrolling | `PENDING_DEVICE_QA` |
| `TEST 14` | `ACTION_SEND` (Share Sheet) and `ACTION_PROCESS_TEXT` (Text Selection) -> consistent classification through `UnifiedUrlRouter` and immediate `GateActivity` sheet | `PENDING_DEVICE_QA` |
| `TEST 15` | `Wallet` tab MWA 2.0 connect (`FakeWallet` and `app.phantom` if configured), `Switch wallet`, and `SKR` balance + CoinGecko USD + delegated exposure + SPL `Revoke` review | `PENDING_DEVICE_QA` |
| `TEST 16` | `Wallet` tab Seeker Genesis Token (SGT) 4-state display (`Verified`, `No SGT found`, `Unable to verify`, `Mainnet data unavailable`) + neutral `Hardware origin: Not verifiable via RPC` | `PENDING_DEVICE_QA` |
| `TEST 17` | `Settings -> Devnet test mode` -> harmless Devnet transaction review (`0.0001 SOL` self-transfer / optional Squads v4 proposal review) and `History` save/clear toggle verification | `PENDING_DEVICE_QA` |
| `TEST 18` | Capture 4 real consumer screenshots (`01-browser-home.png`..`04-wallet-exposure.png`) and `banner-1200x600.png` for `dapp-store/assets/` before running `dapp-store validate` | `PENDING_DEVICE_QA` |

---

## Deferred Post-P1 Backlog

- [ ] **P2 Optional SGT Community Reports:** `Research / Post-P1 (Not shipped in v2.2.0)` — requires signed SGT attestation, quorum thresholds, rate limits, moderation/appeals pipeline, and strict hostname-only privacy before implementation.
