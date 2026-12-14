# Gatolana Privacy Policy

**Application:** Gatolana (`app.gatolana.mobile`)  
**Last Updated:** 2026-12-14

## 1. Non-Custodial Design & Zero Private Key Handling

Gatolana is a non-custodial transaction review and approval application for Solana. Gatolana never creates, imports, accesses, transmits, or stores private keys, seed phrases, or wallet recovery credentials. All signing actions are delegated to external Solana wallets through Mobile Wallet Adapter (MWA 2.0 / Seeker Connect).

## 2. On-Device Verification & Camera Access

- **QR Codes:** Desktop Companion QR codes encode Squads v4 proposal identifiers only (`multisig`, `index`, `cluster`). The Android app independently retrieves and decodes on-chain accounts from Solana RPC before presenting a signing decision.
- **Camera Permission:** Camera access is requested solely to scan QR codes locally using CameraX and pure-JVM ZXing decoding. Camera frames are processed transiently in memory and are never uploaded, logged, or stored.

## 3. Information Processed by the Gatolana Companion Worker

Gatolana uses a Cloudflare Worker backend to proxy CoinGecko / GeckoTerminal market quality requests (so no third-party API keys are embedded inside the Android APK) and to provision isolated Solana Devnet Demo Vault sessions.

When you use the optional **Devnet Demo Vault** flow, the Worker temporarily stores:
- Your public Solana wallet address (added as Member 2 on a temporary Devnet Squads v4 2-of-2 multisig).
- Derived Devnet Squads multisig, vault, and proposal PDAs along with provisioning state.
- Short-lived IP address and wallet rate-limit counters to protect Devnet funding resources against automated abuse.

When you inspect tokens or proposals, public Solana addresses (mint addresses, multisig PDAs, or wallet public keys for read-only SGT/SKR checks) are forwarded to configured Solana RPC nodes and CoinGecko / GeckoTerminal endpoints solely to fulfill your request.

Gatolana does not include third-party advertising SDKs, analytics trackers, or user profiling services, and does not sell user data.

## 4. Local Device History

Gatolana stores recent review summaries and confirmed transaction signatures locally on your Android device (`HistoryStore`) so you can review past actions and open Solana Explorer links. This history remains on your device and is removed if you clear app storage or uninstall the app.

## 5. Third-Party Services & Attribution

Gatolana relies on:
- **Solana RPC providers** for public blockchain reads and transaction submission.
- **CoinGecko / GeckoTerminal APIs** for Mainnet market quality reference data. **Data provided by CoinGecko** ([https://www.coingecko.com](https://www.coingecko.com)).

## 6. Contact

For privacy or security inquiries regarding Gatolana (`app.gatolana.mobile`), refer to the repository issue tracker or the contact address listed in the Solana dApp Store publisher metadata.
