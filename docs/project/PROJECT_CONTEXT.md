# Gatolana — Project Context

- **Package Name:** `app.gatolana.mobile`
- **Current Target Release:** `v2.2.0` (`versionCode = 4`, Consumer Production Release)
- **Previous Baseline Commit:** `f08a3be` (`v2.1.0`, `versionCode = 3`)
- **Primary Stack:**
  - **Android App (`app/`):** Pure Kotlin + Jetpack Compose (Material 3, `SunlitTheme`), CameraX + ML Kit QR scanning, Android WebView (render-only with single-method `@JavascriptInterface postMessage`), `androidx.browser:browser` (`CustomTabsService`), Mobile Wallet Adapter (MWA 2.0 / Seeker Connect).
  - **Cloudflare Worker (`worker/`):** Hono TypeScript edge proxy deployed to `https://gatolana-worker.hiehie3829.workers.dev` (`marketDataTier: "pro"`), providing CoinGecko/GeckoTerminal market enrichment, hostname-only domain guard (`/v1/guard/*`), Seeker SGT/SKR verification (`/v1/seeker/verify`), Helius RPC failover, Digital Asset Links (`/.well-known/assetlinks.json`), `/privacy`, `/terms`, and Devnet Demo Vault endpoints.

---

## Core Architecture (v2.2.0)

1. **Browser-First Consumer Shell (`MainActivity`, 4 Bottom Tabs + Settings):**
   - Bottom navigation (`64.dp`, edge-to-edge `WindowInsets.safeDrawing`): **Browser** (default) | **Scan** | **History** | **Wallet**, with **Settings** in the top-right bar.
   - Preserves "The Gate" brand vectors (`#2457E6` / `#1539A8` / `#54C8FF`), `GatolanaLaunchOverlay` (`LaunchIntroPolicy` skips on external intents, wallet returns, and reduced motion), and button contrast fixes (`049acf2`, `3c1ab8f`).
   - Production Browser Home is free of hackathon demo cards (`Try demo ->`, top-right `Demos` pill, `Demo dApp` shortcut). Devnet testing lives in **Settings -> Devnet test mode** (and **Developer Tools -> Test Scenarios** in debug builds).
2. **Android Default Browser (`ROLE_BROWSER`) & Custom Tabs (`WS-1`):**
   - `DefaultBrowserManager` queries `RoleManager.ROLE_BROWSER`, builds the role request / fallback settings intent, enumerates installed external `https://` browsers excluding `app.gatolana.mobile`, and handles anti-loop external handoff.
   - `BrowserRouterActivity` handles external `http`/`https` `ACTION_VIEW` and Custom Tabs (`EXTRA_SESSION`) intents through `UnifiedUrlRouter`:
     - `BLOCKLISTED` / `SUSPICIOUS` -> `GateActivity` translucent warning sheet.
     - `TOKEN_LINK` / `POOL_LINK` / `SOLANA_PAY` / `SQUADS_PROPOSAL` / `RAW_TX` -> `GateActivity` translucent review sheet.
     - `KNOWN_DOMAIN` (Web3 dApps) -> `MainActivity` Browser tab.
     - `NORMAL` / `UNKNOWN` (regular Web2 sites) -> Option A default (`Open in external browser`, silent handoff) or `Open inside Gatolana` (user-selectable in Settings).
   - `GatolanaCustomTabsService` provides an honest, minimal `androidx.browser.customtabs.CustomTabsService`.
3. **Unified URL Classification & Pre-Nav / SPA Token Interception (`WS-2`):**
   - `UnifiedUrlRouter` wraps `LocalDomainAnalyzer` + `GateIntentParser` as the single classification source of truth across every entry point.
   - Precedence invariant: `BLOCKLISTED > SUSPICIOUS > TOKEN_LINK / POOL_LINK > KNOWN_DOMAIN > NORMAL / UNKNOWN`.
   - Supports 12 Solana platforms (`pump.fun`, `solscan.io`, `dexscreener.com`, `jup.ag`, `birdeye.so`, `geckoterminal.com`, `gmgn.ai`, `raydium.io`, `rugcheck.xyz`, `explorer.solana.com`, `axiom.trade`, `photon-sol.tinyastro.io`), including `pump.fun/<MINT>`, `pump.fun/<prefix>/coin/<MINT>`, `www.solscan.io`, and account-type-aware `solscan.io/account/<ADDRESS>` (verifying on-chain owner before labeling as a token mint).
   - `ProtectedBrowserScreen` intercepts token links pre-navigation and via SPA navigation (`SolanaProviderJs` observer + `doUpdateVisitedHistory` fallback) with an exact-once `Continue to website` decision key.
4. **Immediate QR Results & Shared `TokenResultSheet` (`WS-4`):**
   - `ScanScreen` + `QrScannerView` stop camera preview on first decoded frame and immediately open the expanded `TokenResultSheet` / review sheet without requiring scrolling.
   - Zero banned AI marketing words enforced by `scripts/verify-ui-no-ai-copy.mjs`.
5. **Seeker Integration — SKR & SGT (`WS-5`):**
   - Official SKR mint: `SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3` (6 decimals). Tracks SKR balance, CoinGecko USD value, active delegates, delegated exposure (`min(delegatedAmount, balance) * usdPrice`), SPL `Revoke`, counterfeit SKR mint mismatch, and multi-signal Seeker/SKR claim/airdrop phishing detection aligned between Android `LocalDomainAnalyzer` and Worker `/v1/guard/domain`.
   - Official SGT group: `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`. Displays 4 honest states (`Verified`, `No SGT found`, `Unable to verify`, `Mainnet data unavailable`) plus neutral `Hardware origin: Not verifiable via RPC`.

---

## Strict Privacy & Scope Locks

- **Excluded by design:** `AccessibilityService`, `SYSTEM_ALERT_WINDOW`, background clipboard/screen scraping, permanent background services, EVM/MetaMask/Rabby, auto-sell automation, price-prediction ML, AI chatbots.
- **Hostname-Only Worker Guard:** `/v1/guard/domain` accepts bare hostnames only and rejects any full URL, path, query, fragment, userinfo, or encoded delimiter with `HTTP 400 PRIVACY_HOST_ONLY` without logging or echoing the rejected string.
- **Signing & Secrets:** Release keystore lives outside Git (`/opt/agy-pool/keys/gatolana-release.jks`, SHA-256 `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`, matching live `/.well-known/assetlinks.json`).

---

## Build & QA Environment Split

- **Ubuntu VPS (`/srv/workspace/gatolana`):** Source implementation, Worker typecheck/Vitest (`npm run typecheck && npm test`), `verify-ui-no-ai-copy.mjs`, unified Gradle unit tests + lint + Debug/Release APKs, merged release manifest audit, `apksigner verify`, `verify-apk-no-secrets.mjs`, and APK archival to `/srv/workspace/reports/gatolana/`.
- **Windows Host (`emulator-5554`, Android 16 / API 36, `x86_64`, `FakeWallet`, `app.phantom`):** Live interactive GUI QA (`TEST 01..18`) and real dApp Store screenshot capture. Never fabricated on VPS; tracked as `PENDING_DEVICE_QA` until executed on device.
