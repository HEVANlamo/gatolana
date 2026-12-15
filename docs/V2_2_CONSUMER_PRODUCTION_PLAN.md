# Gatolana — Final Master Implementation Plan (Consumer Production Release — VPS Build Edition)

> [!IMPORTANT]
> **Merged Plan Scope:** Combines `link_interception_plan.md` (Gmail/external link root-cause diagnosis & `ROLE_BROWSER` architecture) with the **GATOLANA — FINAL IMPLEMENTATION DIRECTIVE** (Sections 1–20).
> **VPS Repository Path:** `/srv/workspace/gatolana` (`origin/main` @ `f08a3be`, `v2.1.0`, `versionCode = 3`).
> **VPS vs. Windows QA Boundary:** This autonomous VPS pipeline implements all WS-1..WS-6 code/resource/doc changes, runs Worker typecheck & Vitest, `verify-ui-no-ai-copy.mjs`, `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease`, merged release manifest inspection, `apksigner verify`, and `verify-apk-no-secrets.mjs --require-apk`. Live interactive `emulator-5554` GUI QA (`TEST 01..18`) runs on the Windows host after downloading the verified APKs from `/srv/workspace/reports/gatolana/` and stays marked `PENDING_DEVICE_QA` in VPS reports until executed on device.

---

## 0. Verified Diagnosis & Baseline Facts (`/srv/workspace/gatolana` + VPS Environment)

| Area | Verified Fact on Current Build (`f08a3be`) |
|---|---|
| **External phishing link from Gmail (`https://jupiter-rewards.example/claim-airdrop`)** | `adb shell cmd package query-activities` returns **only 1 handler** (`com.android.chrome`). `adb shell cmd role get-role-holders android.app.role.BROWSER` returns `com.android.chrome`. Gatolana is **not eligible** for `ROLE_BROWSER` because `AndroidManifest.xml` only declares 12 hardcoded Web3 hosts and no generic `http`/`https` browser intent filters. |
| **Gmail internal link opening** | Gmail defaults to Chrome Custom Tabs (`Open web links in Gmail`), querying `android.support.customtabs.action.CustomTabsService`. Without both `ROLE_BROWSER` and genuine Custom Tabs support (and live emulator verification), Gmail bypasses Gatolana. |
| **`pump.fun` & `solscan.io` token link popup** | In `AppViewModel.navigateBrowserUrl()` and `shouldAllowBrowserNavigation()`, `UrlClassification.TOKEN_LINK` falls through straight to WebView load without opening `TokenResultSheet`; `ProtectedBrowserScreen` does not render `TokenResultSheet`; `BrowserFirewallBridge` does not handle SPA navigation; and `GateIntentParser`/`LocalDomainAnalyzer`/`AndroidManifest.xml` miss `pump.fun/<MINT>`, `pump.fun/<prefix>/coin/<MINT>`, `www.solscan.io`, and `solscan.io/account/<ADDRESS>`. |
| **Production Home vs. Hackathon Demo UI** | Current `MainActivity` defaults to `HOME_SCAN` (QR + Squads + Wallet Exposure) with a top `Demos` pill, a `Demo` pill on Home, and a `Try demo →` card in `ProtectedBrowserScreen`. Needs transition to a **real consumer Browser-first app** with zero promotional/demo banners on production Home. |
| **Existing SGT / SKR & Security Core** | Official SKR mint (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals) is already in `FakeTokenDetector.kt`; official SGT Group (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`) and `/v1/seeker/verify` (`ownsValidSgt`, `sgtMint`, `skrBalanceUi`) are live on Worker `gatolana-worker.hiehie3829.workers.dev` (`marketDataTier: "pro"`). |
| **VPS Build & Signing Toolchain** | Ubuntu VPS has `JAVA_HOME=/opt/android-tools/jdk-17`, `ANDROID_HOME=/opt/android-tools/android-sdk`, `GRADLE_USER_HOME=/opt/gradle-home`, `/opt/android-tools/android-sdk/build-tools/35.0.0/apksigner`, Production Release Keystore `/opt/agy-pool/keys/gatolana-release.jks` + `/opt/agy-pool/keys/gatolana-release.env` (`SHA-256 4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`), Cloudflare auth auto-loaded from `/opt/agy-pool/keys/gatolana-cf.env`, and built APKs archived at `/srv/workspace/reports/gatolana/`. Live Android UI QA (`TEST 01..18`) executes on Windows `emulator-5554` (Android 16 / API 36, `x86_64`, `FakeWallet`, `app.phantom`). |

---

## 1. Confirmed Architectural Decisions & Product Boundaries

1. **Regular Web2 Websites (`NORMAL`) — Option A Default + User Choice:**
   - Default preference: **Open regular websites in the user's preferred external browser** (silent handoff, zero popup).
   - User-selectable alternative in **Settings**: **Open regular websites inside Gatolana** (loads cleanly in WebView with zero warning prompt).
   - **External Browser Picker & Anti-Loop Rule:** Never hardcode `com.android.chrome` when another compatible browser is installed/selected. Query all `ACTION_VIEW` + `CATEGORY_BROWSABLE` `https://` handlers excluding `context.packageName` (`app.gatolana.mobile`), let the user choose their preferred external browser in Settings (defaulting to the first non-self browser if unset), and guard against recursive self-routing.
2. **Custom Tabs Support (`CustomTabsService`) — Evidence-Based, Zero Overclaiming:**
   - Add official `androidx.browser:browser` dependency and implement a clean, compliant `CustomTabsService` + Custom Tabs intent handling in `BrowserRouterActivity` (detecting `CustomTabsIntent.EXTRA_SESSION`).
   - Only advertise capabilities actually supported (do not claim unsupported warmup/prefetch/side-sheet capabilities).
   - Verify empirically on Windows `emulator-5554` with actual **Gmail** (internal links ON vs OFF), **Telegram**, **X**, **Discord**, and generic `ACTION_VIEW` intents. Document real observed behavior honestly in the Browser Compatibility Matrix.
3. **Strict Privacy & Android Platform Honesty:**
   - **NEVER** use `AccessibilityService`, `SYSTEM_ALERT_WINDOW`, background clipboard monitoring, permanent background services, or screen scraping of other apps.
   - Reviews trigger **only** on explicit user actions (tapping a link routed to Gatolana, scanning QR, Share Sheet `ACTION_SEND`, text selection `ACTION_PROCESS_TEXT`, or dApp wallet/transaction requests inside Gatolana Browser).
   - Local-first domain analysis; Worker `/v1/guard/*` receives **bare hostnames only** (never full URLs, auth tokens, or private query params); never persist auth/private URLs; provide **Save browsing history** toggle and **Clear history** action.

---

## 2. Workstream Breakdown & Concrete File Plan

### WS-1 — Android Default Browser Eligibility (`ROLE_BROWSER`), `BrowserRouterActivity` & Custom Tabs (CRITICAL P0)

**Target Files:**
- `app/build.gradle.kts` (add `androidx.browser:browser:1.8.0`, bump `versionName = "2.2.0"`, `versionCode = 4`)
- `app/src/main/AndroidManifest.xml`
- **NEW:** `app/src/main/java/app/gatolana/mobile/BrowserRouterActivity.kt`
- **NEW:** `app/src/main/java/app/gatolana/mobile/browser/GatolanaCustomTabsService.kt`
- **NEW:** `app/src/main/java/app/gatolana/mobile/browser/DefaultBrowserManager.kt`
- `app/src/main/java/app/gatolana/mobile/GateActivity.kt`
- `app/src/main/java/app/gatolana/mobile/MainActivity.kt`

**Implementation Details:**
1. **Android `ROLE_BROWSER` Manifest Eligibility (validated against final *merged* release `AndroidManifest.xml`):**
   - Declare `BrowserRouterActivity` (`android:exported="true"`, `android:launchMode="standard"`, `android:excludeFromRecents="true"`, `android:theme="@style/Theme.Gatolana.GateSheet"`) with:
     - Generic `ACTION_VIEW` + `CATEGORY_DEFAULT` + `CATEGORY_BROWSABLE` for `http` and `https` (no `android:host`).
     - Verified MIME-typed `ACTION_VIEW` filter (`http` / `https` with `text/html`, `text/plain`, `application/xhtml+xml`, `application/vnd.wap.xhtml+xml`).
   - Declare `<category android:name="android.intent.category.APP_BROWSER" />` on `MainActivity` (alongside launcher filter) for Android 12–16 `RoleManager` / Settings Default Browser picker eligibility.
   - Inspect `app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml` after build on VPS to confirm no duplicate/conflicting filters, `Theme.Gatolana.Starting` ONLY on `MainActivity`, and explicit `exported` flags.
2. **`DefaultBrowserManager.kt`:**
   - `isDefaultBrowser(context)`: uses `RoleManager.isRoleHeld(RoleManager.ROLE_BROWSER)` on API 29+ (fallback to `PackageManager.resolveActivity` on API 26–28).
   - `buildRequestDefaultBrowserIntent(context)`: uses `RoleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)` when `isRoleAvailable(ROLE_BROWSER)`, falling back to `Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS`.
   - `listExternalBrowsers(context)`: queries all installed `https://` browsers excluding `context.packageName`, returning `(packageName, appLabel)` for Settings preference + anti-loop handoff.
   - `openInExternalBrowser(context, url, preferredPackage)`: opens URL in user's preferred external browser (or first non-self browser), never targeting `app.gatolana.mobile`.
   - Refresh default browser state in `MainActivity.onResume()` and on ActivityResult return from the role dialog.
3. **`BrowserRouterActivity.kt` (Unified Cold/Warm/onNewIntent Entry Point):**
   - Handles external `ACTION_VIEW` (`http`, `https`), forwarding through the **Unified URL Classification Engine** (WS-2):
     - **`BLOCKLISTED` / `SUSPICIOUS`** → Immediately launches/renders `GateActivity` translucent warning sheet over the calling app (`Go back` primary; `Continue anyway` only for `SUSPICIOUS`).
     - **`TOKEN_LINK` / `POOL_LINK` / `SOLANA_PAY` / `SQUADS_PROPOSAL` / `RAW_TX`** → Launches `GateActivity` translucent review sheet (`TokenResultSheet` / review sheet) directly over the calling app (`Go back` returns to Gmail/Telegram/X; `Continue to website` opens target URL cleanly without re-triggering Gatolana).
     - **`KNOWN_DOMAIN`** (Web3 dApp like `jup.ag`, `pump.fun`, `raydium.io`) → Hands off to `MainActivity` Browser tab (`FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_SINGLE_TOP or FLAG_ACTIVITY_CLEAR_TOP`) to browse with Wallet Standard / `window.solana` firewall.
     - **`NORMAL` / `UNKNOWN` (non-suspicious Web2)** → Checks user preference (`RegularWebsiteBehavior`):
       - `EXTERNAL_BROWSER` (default Option A): silently dispatches to preferred non-self browser via `DefaultBrowserManager.openInExternalBrowser()` and calls `finish()` (zero popup, zero loop).
       - `INSIDE_GATOLANA`: hands off to `MainActivity` Browser tab (zero warning popup).
4. **`GatolanaCustomTabsService.kt`:**
   - Subclasses `androidx.browser.customtabs.CustomTabsService` with minimal honest implementation (`warmup`, `newSession`, `mayLaunchUrl` returning conservative truth, no fabricated extras).
   - Registered with `<action android:name="android.support.customtabs.action.CustomTabsService" />` in `AndroidManifest.xml`.

---

### WS-2 — Unified URL Classification Engine & Critical `TOKEN_LINK` Popup Fix (CRITICAL P0)

**Target Files:**
- **NEW:** `app/src/main/java/app/gatolana/mobile/security/UnifiedUrlRouter.kt` (single source of truth wrapping `LocalDomainAnalyzer` + `GateIntentParser`)
- `app/src/main/java/app/gatolana/mobile/security/LocalDomainAnalyzer.kt`
- `app/src/main/java/app/gatolana/mobile/data/GateIntentParser.kt`
- `app/src/main/java/app/gatolana/mobile/browser/BrowserFirewallBridge.kt`
- `app/src/main/java/app/gatolana/mobile/browser/SolanaProviderJs.kt`
- `app/src/main/java/app/gatolana/mobile/browser/ProtectedBrowserScreen.kt`
- `app/src/main/java/app/gatolana/mobile/data/AppViewModel.kt`
- `app/src/main/java/app/gatolana/mobile/ui/components/TokenResultSheet.kt`

**Implementation Details:**
1. **Single Shared Classification Engine (`UnifiedUrlRouter`):**
   - Used identically across `BrowserRouterActivity`, `GateActivity`, `ProtectedBrowserScreen`, `AppViewModel`, QR scanner, `ACTION_SEND`, and `ACTION_PROCESS_TEXT`.
   - Remove conflicting `classifyBrowserHostFallback()` in `ProtectedBrowserScreen.kt` (fixes `jupiter-rewards.example` inconsistency: `jupiter-rewards.example` is consistently `SUSPICIOUS`, `drainer-demo.example` is consistently `BLOCKLISTED`).
   - **Precedence invariant:** `BLOCKLISTED` > `SUSPICIOUS` > `TOKEN_LINK` / `POOL_LINK` > `KNOWN_DOMAIN` > `NORMAL` / `UNKNOWN`. Security warnings always win; a known domain never exempts a token or transaction from review.
2. **Complete Solana Token & Account URL Parsing (12 Platforms):**
   - **`pump.fun` / `www.pump.fun`:**
     - `/coin/<MINT>`, `/<prefix>/coin/<MINT>` (generic two-segment prefix handling without embedding forbidden copy literal), and root `/<MINT>` (only when first segment decodes as a valid 32-byte Base58 Solana pubkey; ordinary routes like `/`, `/board`, `/profile`, `/create` remain `KNOWN_DOMAIN`).
   - **`solscan.io` / `www.solscan.io`:**
     - `/token/<MINT>` → `TokenInspection` (preserves `?cluster=devnet` / `?cluster=mainnet-beta`).
     - `/account/<ADDRESS>` → **Account-type aware!** Distinguish mint vs wallet/program account before labeling as a token mint: classify with `verifyAccountType = true` so `TokenResultSheet` inspects on-chain owner (`Tokenkeg...` / `TokenzQd...` mint vs System/Wallet/Program account) and **never mislabels an arbitrary wallet address as a token mint**!
   - **All other 10 platforms verified:** `dexscreener.com` (pool), `jup.ag` (`/tokens/`, `/swap/`), `birdeye.so`, `geckoterminal.com` (`/tokens/`, `/pools/`), `gmgn.ai` (`/sol/token/`, `/solana/token/`), `raydium.io` (swap query + pools), `rugcheck.xyz`, `explorer.solana.com` (`/token/`, `/address/` with account-type honesty + `?cluster=`), `axiom.trade`, `photon-sol.tinyastro.io`.
   - Preserve trailing slashes, `www.` subdomains, and legitimate query parameters (`?cluster=devnet`).
   - Unify `AppViewModel.handleGateInput()` to delegate directly to `GateIntentParser.parse()` (removing narrow duplicate `parseDirectTokenPlatformUrl` that dropped `?cluster=devnet`).
3. **Pre-Navigation + SPA Token Link Interception in `ProtectedBrowserScreen`:**
   - **Address bar (`navigateBrowserUrl`) & WebView links (`shouldAllowBrowserNavigation` / `shouldOverrideUrlLoading`):** Intercept `TOKEN_LINK` *before* WebView loads the page; open shared `TokenResultSheet` immediately over `ProtectedBrowserScreen`.
   - **SPA pre-navigation & client-side routing (`pump.fun` / `solscan.io` Next.js apps):** Combine:
     1. Lightweight injected navigation observer in `SolanaProviderJs.kt` (intercepting anchor click / `history.pushState` / `history.replaceState` on known Web3 hosts cleanly through the existing single-method `@JavascriptInterface postMessage`, reading origin from `webView.url` on main thread), PLUS
     2. `doUpdateVisitedHistory()` fallback with automatic `webView.goBack()` if the user taps `Go back` on an SPA-triggered sheet.
   - **Exact-once `Continue to website` & Anti-Duplicate-Popup Guard:**
     - Deduplicate using a scoped one-shot token decision key (`normalizedHost:kind:address:cluster`), cleared immediately once consumed or when navigating away to a non-token URL.
     - Redirects (`www.`, trailing `/`, `?tab=trades`) for that exact approved token load once without re-prompting; navigating to any other token triggers a fresh review popup.

---

### WS-3 — Production Consumer Home Screen, Navigation Refactor & Removal of Try Demo (P0)

**Target Files:**
- `app/src/main/java/app/gatolana/mobile/MainActivity.kt`
- `app/src/main/java/app/gatolana/mobile/data/AppViewModel.kt`
- `app/src/main/java/app/gatolana/mobile/browser/ProtectedBrowserScreen.kt`
- **NEW:** `app/src/main/java/app/gatolana/mobile/ui/screens/ScanScreen.kt`
- **NEW:** `app/src/main/java/app/gatolana/mobile/ui/screens/WalletScreen.kt`
- **NEW:** `app/src/main/java/app/gatolana/mobile/ui/screens/SettingsScreen.kt`
- `app/src/main/java/app/gatolana/mobile/ui/screens/HomeScanScreen.kt`
- `app/src/main/java/app/gatolana/mobile/ui/screens/DemoScenariosScreen.kt` (retained for Debug Developer Tools / non-prominent judge Devnet verification only)
- `app/src/main/java/app/gatolana/mobile/ui/screens/ConfirmationHistoryScreen.kt`
- `app/src/main/java/app/gatolana/mobile/ui/components/TokenResultSheet.kt`
- `app/src/main/java/app/gatolana/mobile/ui/components/WalletExposureCard.kt`

**Implementation Details:**
1. **Default Destination = `Browser` (Consumer Production Home):**
   ```text
   Gatolana                              Settings

   [ Search or enter website                   ]

   Jupiter       Pump.fun       Raydium

   Recent
   jup.ag
   pump.fun
   solscan.io

   [Optional compact dismissible strip if !isDefaultBrowser: "Set as default browser"]

   Browser      Scan      History      Wallet
   ```
   - **Remove completely from production Home/Browser:**
     - `Try demo →` card
     - `Demos` top-right pill
     - `Demo dApp` shortcut pill on production Browser Home (`Jupiter`, `Pump.fun`, `Raydium` only on production Home; `Demo dApp` lives under `Settings → Developer Tools → Test Scenarios` in Debug, or secondary `Settings → Devnet test mode` in Release)
     - Promotional banners, attack sandbox cards, fake portfolio balances, hardcoded simulated results, and developer-oriented explanations.
   - Preserve **"The Gate"** logo and `GatolanaLaunchOverlay` cold-launch animation (`LaunchIntroPolicy` skips on external links, QR intents, wallet returns, and reduced motion).
2. **4-Tab Bottom Navigation:** `Browser` (default) | `Scan` | `History` | `Wallet` (`64.dp` compact bar).
3. **Settings Screen (Top-Right Gear / `Settings`):**
   - **Default browser:** Live `ROLE_BROWSER` status + 1-tap `Set as default browser` button.
   - **Regular websites:** `Open in external browser` (default, with installed browser selector excluding Gatolana) vs `Open inside Gatolana`.
   - **Third-party app links note:** *"Some apps open links internally. Choose Open in browser to review these links with Gatolana."* + `Open Android link settings`.
   - **Privacy:** `Save browsing history` toggle + `Clear history` button.
   - **Network:** `Mainnet` / `Devnet`.
   - **Developer Tools / Devnet Verification:** `BuildConfig.DEBUG` -> `Developer Tools → Test Scenarios`; `Release` -> clean secondary `Devnet test mode`.

---

### WS-4 — Complete UI, Layout & Copy Audit + Immediate QR Sheet + Unified `TokenResultSheet` (P0)

**Target Files:** All `app/src/main/java/app/gatolana/mobile/ui/**/*.kt`, `browser/*.kt`, `GateActivity.kt`, `MainActivity.kt`, `app/src/main/res/values/strings.xml`, `scripts/verify-ui-no-ai-copy.mjs`.

1. **Exhaustive Copy Audit:**
   - Zero occurrences of all 11 banned AI words (`smart`, `powerful`, `advanced`, `seamless`, `instant`, `protection`, `companion`, `journey`, `confidence`, `comprehensive`, `intelligence`). `node /srv/workspace/gatolana/scripts/verify-ui-no-ai-copy.mjs` MUST exit `0`.
   - Standardize concise banking/financial labels: `Browser`, `Scan`, `History`, `Wallet`, `Connect wallet`, `Review transaction`, `Token details`, `Market data`, `Permissions`, `Continue`, `Continue to website`, `Go back`, `Reject`, `Settings`.
   - Move deep technical addresses, PDAs, raw JSON, and extension tags into expandable `Technical details` sections.
2. **Layout & Visual Fixes:**
   - Fix `MAINNET` / `DEVNET` badges (`maxLines = 1`, `softWrap = false`), `imePadding()`, `WindowInsets.safeDrawing`, `GateActivity` `statusBarsPadding()`, high-contrast buttons.
3. **Immediate QR Scan Results (`ScanScreen.kt` + `QrScannerView.kt` + `AppViewModel.kt`):**
   - On first decoded frame: immediately stop/close camera preview → open expanded `TokenResultSheet` (or `TransactionReviewScreen` / `SuspiciousWebsiteSheet`) immediately with loading placeholders → populate real data → zero scrolling needed to see primary result.
   - Handle all 8 QR cases cleanly without auto-navigating before review.
4. **Shared `TokenResultSheet`:**
   - Supports both token mints (reference price or honest `Reference price unavailable` — never `$0.00`, market data, permissions, `Token identity mismatch`, `Data by CoinGecko` clickable attribution) AND honest non-mint Solscan `/account/` addresses (`Wallet / non-mint account` notice), plus `[ Go back ]` + `[ Continue to website ]` or `[ Scan again ]` + `[ Close ]`.

---

### WS-5 — Seeker Bonus: SKR Integration & Seeker Genesis Token (SGT) (P1) + Optional SGT Reports Research (P2)

**Target Files:**
- `app/src/main/java/app/gatolana/mobile/security/WalletExposureScanner.kt`
- `app/src/main/java/app/gatolana/mobile/security/TransactionEconomicImpactAnalyzer.kt`
- `app/src/main/java/app/gatolana/mobile/security/FakeTokenDetector.kt`
- `app/src/main/java/app/gatolana/mobile/security/LocalDomainAnalyzer.kt`
- `app/src/main/java/app/gatolana/mobile/ui/screens/WalletScreen.kt`
- `worker/src/routes/review.ts` (verify existing `/v1/seeker/verify`)

1. **SKR Integration (Official Mint: `SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals):**
   - SKR Wallet Exposure: actual balance + CoinGecko USD + active delegates + `min(delegatedAmount, balance) * usdPrice` + SPL Revoke.
   - SKR Transaction Review: exact SKR quantity, CoinGecko USD, clear transfer vs. spender approval separation.
   - Counterfeit `SKR` mint mismatch + multi-signal deceptive Seeker/SKR claim domain detection (`seeker-claim-airdrop.example`).
2. **SGT Integration (Official Group `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`):**
   - Cleanly show all 4 distinct states in `Wallet` tab: `Verified`, `No SGT found`, `Unable to verify`, `Mainnet data unavailable`.
   - Show `Hardware origin: Not verifiable via RPC` in neutral gray; never gate core features behind SGT or SKR.
3. **Optional SGT Community Reports (P2):** Research/design doc only; must NOT ship unvalidated public reporting.

---

### WS-6 — Wallet Verification, Persistent Docs & dApp Store Readiness (P0 / P1)

1. Preserve MWA 2.0 + Seeker Connect + Helius RPC fixes + optional collapsed Squads Co-Signer.
2. Update `dapp-store/config.yaml` (`version 2.2.0`, production copy, screenshot paths, banner, privacy/terms/support URLs, testing instructions).
3. Update `README.md` (Honest Browser & Wallet Compatibility Matrices, dApp Store Readiness Checklist, Android/Custom Tabs limits) and the 5 persistent repo-root docs: `PROJECT_CONTEXT.md`, `CURRENT_TASKS.md`, `KNOWN_BUGS.md`, `DECISIONS.md`, `CHANGELOG.md`.
4. Do NOT submit/publish to dApp Store; never fabricate live emulator results on VPS (`TEST 01..18` remain `PENDING_DEVICE_QA` until verified on Windows `emulator-5554`).

---

## 3. VPS Automated Build & Verification Checklist

1. `node /srv/workspace/gatolana/scripts/verify-ui-no-ai-copy.mjs` -> `0` banned words.
2. `cd /srv/workspace/gatolana/worker && npm run typecheck && npm test` -> 100% pass (deploy Worker only if `worker/` changed).
3. Unified Gradle build (with `/opt/agy-pool/keys/gatolana-release.env` sourced):
   `./gradlew --no-daemon --no-configuration-cache testDebugUnitTest lintDebug assembleDebug assembleRelease --stacktrace`
4. Inspect merged manifest (`app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`).
5. Copy all Debug + Signed Release APKs to `/srv/workspace/reports/gatolana/`, verify `apksigner verify --verbose --print-certs` (`4ed3a19f25de2075fe517ae3720f4d15cdc0366b8df4d7ef16bf444368f46666`), update `SHA256SUMS.txt`, run `node /srv/workspace/gatolana/scripts/verify-apk-no-secrets.mjs --require-apk /srv/workspace/reports/gatolana/*.apk`, write `/srv/workspace/reports/gatolana/V2_2_SUMMARY.md`, and push cleanly to `origin/main`.
