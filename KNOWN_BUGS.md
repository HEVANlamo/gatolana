# Gatolana — Known Bugs & Platform Limitations

This file records verified Android platform boundaries, honest limitations, and open items without hiding constraints or overclaiming unsupported capabilities.

---

## 1. Android Platform & Third-Party Browser Limitations (By Design / OS Constraint)

1. **Third-Party Closed In-App Browsers (Telegram, X, Discord, Gmail Internal WebView/Pinned Chrome Custom Tab):**
   - Some Android apps open tapped links inside their own private in-app WebView or explicitly pin `com.android.chrome` as their Custom Tabs provider even when Gatolana holds `android.app.role.BROWSER`.
   - **Why Gatolana does not bypass this:** Gatolana strictly prohibits `AccessibilityService`, `SYSTEM_ALERT_WINDOW` overlays, and screen scraping.
   - **Supported user workflow:** Choose **Open in browser** inside the third-party app, disable internal link opening in that app's settings (e.g., Gmail -> *Open web links in Gmail* OFF), use **Share -> Inspect in Gatolana** (`ACTION_SEND`), or **Highlight text -> Check with Gatolana** (`ACTION_PROCESS_TEXT`).
   - **Empirical status for v2.2.0:** Exact Custom Tabs binding behavior for Gmail (ON vs OFF), Telegram, X, and Discord is marked `PENDING_DEVICE_QA` until verified live on Windows `emulator-5554`.

2. **Minimal Custom Tabs Service Capabilities (`GatolanaCustomTabsService`):**
   - Gatolana implements only the core `CustomTabsService` lifecycle needed to accept standard Custom Tabs intents cleanly. It intentionally does not advertise or fabricate unsupported speculative prefetch, warmup side-sheet, or engagement-signal features.

3. **External dApp -> External Wallet MWA Signing Boundary:**
   - Gatolana reviews transactions and signatures routed through Gatolana (Gatolana Browser, intercepted links, QR scans, share/text intents, `solana:` URIs, `gatolana://review-tx`, Wallet Exposure `Revoke`, and optional Squads v4 proposals).
   - Gatolana **cannot** intercept direct MWA signing sessions initiated between Chrome/another external browser and Phantom, Solflare, or Backpack.

4. **Hardware Signing Origin Cannot Be Proven via RPC Alone:**
   - Mainnet RPC confirms Token-2022 SGT membership (`GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te`) and SKR token holdings, but cannot cryptographically attest whether a private key resides in Seeker Seed Vault hardware. Gatolana displays `Hardware origin: Not verifiable via RPC` neutrally.

---

## 2. Pending Device Verification & Pre-Submission Items (`PENDING_DEVICE_QA`)

1. **Windows `emulator-5554` Interactive QA (`TEST 01..18`):**
   - All v2.2.0 interactive GUI flows (including `ROLE_BROWSER` switching, Gmail ON/OFF, Option A external browser handoff, `pump.fun`/`solscan.io` Next.js SPA navigation, immediate CameraX QR sheet, SKR exposure, and 4-state SGT display) cannot run natively on the headless Ubuntu VPS and remain `PENDING_DEVICE_QA`.
2. **Real dApp Store Media Assets Missing Until Device Capture:**
   - `dapp-store/assets/icon-512.png` is present, but `dapp-store/assets/banner-1200x600.png` and the 4 consumer screenshots (`dapp-store/assets/screenshots/01-browser-home.png` through `04-wallet-exposure.png`) are intentionally absent until captured from a verified v2.2.0 build on emulator/Seeker. Do not run `dapp-store validate` or publish before capturing real screenshots.
3. **Physical Hardware Checks Pending:**
   - Live physical camera QR decoding (virtual emulator camera lacks a real optical target), physical Solana Seeker Seed Vault MWA signing, and Android 12+ `autoVerify` Digital Asset Links on a physical device with the signed release APK remain pending physical hardware verification.
4. **Live Third-Party Web3 dApp Compatibility Inside WebView:**
   - Third-party dApps (`jup.ag`, `pump.fun`, `raydium.io`) evolve their frontend Wallet Standard / `window.solana` expectations independently; live end-to-end transaction tap-through inside `ProtectedBrowserScreen` requires interactive verification on `emulator-5554` / Seeker.

---

## 3. Resolved Bugs From Earlier Builds (Preserved in v2.2.0)

- **Resolved in `a49f821`:** Tatum RPC rate-limit failures (`429`) replaced by Helius secret RPC URLs with immediate failover.
- **Resolved in `3c1ab8f`:** Edge-to-edge `WindowInsets.safeDrawing` clipping, oversized bottom bar (standardized to `64.dp`), and `GateActivity` status-bar overlap (`statusBarsPadding()`).
- **Resolved in `049acf2`:** Low button contrast on Sunlit surfaces and cluttered proposal review cards.
- **Resolved in v2.2.0 (Stage 1):**
  - `ROLE_BROWSER` ineligibility caused by manifest listing only 12 hardcoded hosts without generic `http`/`https` browser filters.
  - `TOKEN_LINK` falling through directly to WebView without opening `TokenResultSheet`, missing SPA navigation interception, and missing `pump.fun/<MINT>`, `pump.fun/<prefix>/coin/<MINT>`, `www.solscan.io`, and `solscan.io/account/<ADDRESS>` parsing.
  - Conflicting `classifyBrowserHostFallback()` logic causing inconsistent classification across Browser vs GateActivity.
  - Worker `/v1/guard/domain` previously flagging single soft bait words alone and missing multi-signal Seeker/SKR claim/airdrop detection and `drainer-demo.example` blocklist parity with Android `LocalDomainAnalyzer`.
