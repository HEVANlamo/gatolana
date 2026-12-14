# Solana dApp Store Packaging & Asset Guide (`dapp-store/`)

This directory holds the Solana Mobile dApp Store submission metadata and assets for **Gatolana** (`app.gatolana.mobile`).

## Current Asset Status (Honest Checklist)

| Asset / File | Spec | Status | Notes |
|---|---|---|---|
| `config.yaml` | Publisher CLI config | Ready (placeholder URLs/NFT addresses) | Update `website` / legal URLs to your deployed Worker domain before publishing |
| `PRIVACY.md` | Privacy policy | Ready | Mirrors `/privacy` served by Worker |
| `assets/icon.svg` | Vector source mark | Ready | Clean geometric brand mark (`#2457E6` / `#FFFFFF` / `#087F5B`) |
| `assets/icon-512.png` | `512 × 512` PNG | Ready | Rendered from brand mark |
| `assets/banner-1200x600.png` | `1200 × 600` PNG | **Pending Wave 3** | Create after real UI screenshots are captured |
| `assets/screenshots/01-home-scan.png` | `>= 1080px` real capture | **Pending Wave 3** | Capture Home / Scan screen on Android Emulator (`FakeWallet`) or Seeker |
| `assets/screenshots/02-transaction-review.png` | `>= 1080px` real capture | **Pending Wave 3** | Capture Transaction Review screen showing Asset Changes, Market Quality (`Data provided by CoinGecko`), and Permission Changes |
| `assets/screenshots/03-technical-details.png` | `>= 1080px` real capture | **Pending Wave 3** | Capture Technical Details screen showing decoded Squads v4 instructions and Token-2022 extensions |
| `assets/screenshots/04-confirmation-history.png` | `>= 1080px` real capture | **Pending Wave 3** | Capture Confirmation / History screen with a real Devnet Explorer signature |

> **No fabricated screenshots:** Real screenshots are intentionally omitted until captured directly from a clean install of the signed Release APK on Android Emulator (`FakeWallet`) or Solana Seeker hardware.

## Pre-Submission Verification Steps

1. **Build Signed ABI-Split Release APKs (`arm64-v8a` for Seeker + `x86_64` for Emulators):**
   Keep the release keystore strictly outside this repository (never commit `*.jks` or `*.keystore`).
   ```bash
   GATOLANA_WORKER_BASE_URL="https://<your-worker-domain>" \
   GATOLANA_KEYSTORE_PATH="/path/outside/repo/gatolana-release.jks" \
   GATOLANA_KEYSTORE_PASSWORD="<store-password>" \
   GATOLANA_KEY_ALIAS="<key-alias>" \
   GATOLANA_KEY_PASSWORD="<key-password>" \
   ./gradlew assembleRelease -PenableAbiSplits=true
   ```

2. **Verify Zero Secrets in Built APKs & Repository:**
   ```bash
   node scripts/verify-apk-no-secrets.mjs --require-apk app/build/outputs/apk/release
   ```
   Confirm exact output: `PASS: 0 secrets matched (...)`.

3. **Configure Digital Asset Links (`/.well-known/assetlinks.json`):**
   Extract the release signing certificate SHA-256 fingerprint:
   ```bash
   keytool -list -v -keystore /path/outside/repo/gatolana-release.jks -alias <key-alias> | grep "SHA256:"
   ```
   Configure `ANDROID_RELEASE_SHA256` on the Cloudflare Worker and verify:
   ```bash
   curl -sS https://<your-worker-domain>/.well-known/assetlinks.json
   ```

4. **Capture Real Screenshots on Emulator / Seeker:**
   Install `app/build/outputs/apk/release/app-arm64-v8a-release.apk` (Seeker) or `app-x86_64-release.apk` (Emulator) onto a clean device and save the 4 real PNG screenshots under `dapp-store/assets/screenshots/`.

5. **Validate & Publish with `@solana-mobile/dapp-store-cli`:**
   ```bash
   cd dapp-store
   npx @solana-mobile/dapp-store-cli validate -k /path/outside/repo/publisher-keypair.json -b "$ANDROID_HOME/build-tools/35.0.0"
   ```
   Once validation passes, run `create app`, `create release`, and `publish submit` per the Solana Mobile dApp Store publishing documentation.
