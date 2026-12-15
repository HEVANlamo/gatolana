# Gatolana — Known Limitations & Environment Constraints

1. **Android 12+ Third-Party Domain Link Routing (`pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com`):**
   - Gatolana does not own those six third-party domains and therefore cannot pass automatic `assetlinks.json` verification for them.
   - Users must manually enable those supported web addresses once via Android Settings (`Open Android link settings` button inside Gatolana).
   - Some in-app browsers (e.g., Chrome Custom Tabs inside Telegram/X) may open links internally unless the user opens in default browser or uses `ACTION_SEND` / `ACTION_PROCESS_TEXT`.
   - External link tests in this QA pass verified `ACTION_VIEW` routing via ADB intent dispatch; real-world tap routing from third-party messaging apps depends on the user enabling the 6 domains in Android Settings.

2. **Release Keystore Signing:**
   - The production release keystore matching `/.well-known/assetlinks.json` (`4E:D3:A1...66:66`) is not stored on this local QA host.
   - `assembleRelease` built and verified R8-minified unsigned release APKs (`2.90 MB` universal, 0 secrets). Final release signing must be run on the release host with the keystore to enable verified App Links and clear Phantom's unverified identity warning.

3. **Launcher Icon:**
   - Debug/release build currently uses the default Android adaptive launcher icon on cold splash; replace `ic_launcher` with the Gatolana shield icon before final store submission if desired.

4. **Transient Public Devnet RPC Blips on Android Client:**
   - While the Cloudflare Worker uses Helius RPC, the Android client's default `BuildConfig.SOLANA_DEVNET_RPC_URL` points to `https://api.devnet.solana.com` (public Devnet). During live QA, one transient `UnknownHostException` occurred on the emulator and recovered cleanly via the `Try Again` button.

5. **Third-Party Wallets & Physical Seeker Hardware:**
   - Phantom, Solflare, Backpack, and Solana Seeker Seed Vault Wallet were not installed on the local x86_64 emulator and remain `NOT TESTED` in this environment.
   - Physical camera QR scanning was not exercised against a real camera feed on the emulator; QR intent parsing and bottom-sheet rendering were verified via unit tests and live token/URL flows.

6. **No Silent Interception of External dApp <-> Wallet Sessions:**
   - Gatolana only reviews transactions routed through Gatolana (`gatolana://`, `solana:`, QR, Squads Co-Signer, direct transfer review) and does not use `AccessibilityService` or background screen monitoring.
