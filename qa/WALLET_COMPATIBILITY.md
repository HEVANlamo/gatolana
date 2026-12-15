# Gatolana — Wallet Compatibility & Identity Report

**Architecture:** Wallet-independent Solana Mobile Wallet Adapter (MWA) integration (`SeekerWalletManager.kt`, `WalletRegistry.kt`). Zero wallet-specific hardcoding.

## Compatibility Matrix

| Wallet | Status on Test Device | Verification Notes |
|---|---|---|
| **FakeWallet** (`com.solana.mobilewalletadapter.fakewallet`) | **PASS (Verified Live)** | Connected Devnet wallet `HVnLimdLsh3nKmzGvBYsby6ZdXwsE5DtaVNABwvQVvhP`; signed & confirmed Squads v4 Proposal A Reject and Proposal B Approve & Execute on Devnet. |
| **Phantom** | **NOT TESTED** | Supported via standard MWA protocol; not installed on local Android 16 emulator. |
| **Solflare** | **NOT TESTED** | Supported via standard MWA protocol; not installed on local Android 16 emulator. |
| **Backpack** | **NOT TESTED** | Supported via standard MWA protocol; not installed on local Android 16 emulator. |
| **Seeker Seed Vault Wallet** | **NOT TESTED** | Supported via Seeker Connect / MWA; requires physical Solana Seeker hardware. |

## Digital Asset Links & Identity Verification Findings

- **Identity URI configured in APK:** `https://gatolana-worker.hiehie3829.workers.dev`
- **Identity Icon:** `/favicon.png` (verified rendering inside FakeWallet authorization prompt: `qa/screenshots/after/02_fakewallet_connect_prompt.png`).
- **Live `/.well-known/assetlinks.json` SHA-256 fingerprint:**
  `4E:D3:A1:9F:25:DE:20:75:FE:51:7A:E3:72:0F:4D:15:CD:C0:36:6B:8D:F4:D7:EF:16:BF:44:43:68:F4:66:66`
- **Debug APK signing SHA-256 on emulator:**
  `47:EB:6D:AE:65:F4:F6:AF:C1:8C:3A:E8:0C:A0:87:BA:00:96:7D:A3:75:75:AB:86:A5:B5:7C:10:F7:3E:31:E7`
- **Diagnosis:** Because the locally built **debug** APK uses the local Android debug keystore rather than the production release keystore whose SHA-256 is published in `assetlinks.json`, `adb shell pm get-app-links app.gatolana.mobile` reports state `1024` and FakeWallet displays `Status: Verification failed` on debug builds. Signing the **Release APK** with the release keystore matching `4E:D3:A1...66:66` is required for verified App Links and Phantom identity verification.

## Honest Scope Notice
- Gatolana reviews transactions and links routed to Gatolana (`ACTION_VIEW` for 6 user-enabled domains, `ACTION_SEND`, `ACTION_PROCESS_TEXT`, `solana:` URIs, `gatolana://` URIs, QR scans, and Squads v4 proposals).
- Android/MWA does **not** permit an independent app to silently intercept signing requests initiated directly between an external third-party dApp and Phantom/Solflare/Backpack without integration or routing through Gatolana.
