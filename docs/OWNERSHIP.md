# Gatolana — Wave 1 Integration Ownership (`docs/OWNERSHIP.md`)

This file locks directory and file ownership for **Wave 1 (7 parallel agents)** inside `/srv/workspace/gatolana`, aligned with `docs/MASTER_PLAN.md` Architecture Amendment v1.1.

## Frozen Wave 0 Contracts (Read-Only During Wave 1)

Agents 1–7 MUST NOT modify these shared contract files during Wave 1 without explicit coordination from the Integration Lead:

- `docs/API_CONTRACT.md`
- `docs/OWNERSHIP.md`
- `worker/src/types.ts`
- `app/src/main/java/app/gatolana/mobile/data/Models.kt`
- `test-vectors/*` (maintained solely by `scripts/generate-test-vectors.mjs`)

---

## Agent Directory Ownership Matrix

| Agent | Role | Owned Paths (Read/Write) | Acceptance Target |
|---|---|---|---|
| **Agent 1** | Kotlin Wire + Token-2022 | `app/src/main/java/app/gatolana/mobile/solana/wire/`<br>`app/src/main/java/app/gatolana/mobile/solana/token2022/`<br>`app/src/test/java/app/gatolana/mobile/solana/wire/`<br>`app/src/test/java/app/gatolana/mobile/solana/token2022/` | `CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder`, ALT resolution (56B header skip), `Token2022Inspector` (`ExtensionType` tags `1, 6, 9, 12, 14, 18, 21, 23`) pass 100% of `test-vectors/`. |
| **Agent 2** | Kotlin Squads + Review | `app/src/main/java/app/gatolana/mobile/solana/squads/`<br>`app/src/main/java/app/gatolana/mobile/solana/review/`<br>`app/src/test/java/app/gatolana/mobile/solana/squads/`<br>`app/src/test/java/app/gatolana/mobile/solana/review/` | `MultisigAccountDecoder`, `ProposalAccountDecoder`, `VaultTransactionDecoder` (full header incl. `Vec<u8> ephemeralSignerBumps`), `VaultMessageDecoder`, local `proposalApprove`/`proposalReject` builder, `InstructionResolver`, `AssetChangeAnalyzer`, `PermissionAnalyzer`, `TransactionReviewBuilder`, `ProposalReviewState` pass 100% of `test-vectors/`. |
| **Agent 3** | CoinGecko Worker | `worker/src/market/` (`marketDataProvider.ts`, `cache.ts`, `routes.ts`)<br>`worker/test/market/` | Keyless CoinGecko + GeckoTerminal default, drop-in Pro/Analyst upgrade via `COINGECKO_API_KEY`, honest `Reference price unavailable` rule (never `$0.00`), edge caching & rate-limit handling, CoinGecko attribution, Vitest suite. |
| **Agent 4** | Squads Devnet Backend | `worker/src/demo/` (`demoVault.ts`, `routes.ts`)<br>`worker/src/proposal/` (`proposalService.ts`, `routes.ts`)<br>`worker/src/seeker/` (`seekerService.ts`, `routes.ts`)<br>`worker/src/wellknown/` (`assetlinks.ts`)<br>`worker/test/demo/`<br>`worker/test/proposal/`<br>`worker/test/seeker/` | Per-session Devnet Vault provisioning state machine (`SESSION_CREATED` -> `READY_FOR_JUDGE`), 2 real Devnet proposals (Token-2022 trap + clean transfer), unsigned vote tx builder, mainnet SGT/SKR verification, `/.well-known/assetlinks.json`, Vitest suite. |
| **Agent 5** | Android Integration Lead | `app/src/main/java/app/gatolana/mobile/MainActivity.kt`<br>`app/src/main/java/app/gatolana/mobile/GateActivity.kt`<br>`app/src/main/java/app/gatolana/mobile/wallet/`<br>`app/src/main/java/app/gatolana/mobile/data/ProxyApiClient.kt`<br>`app/src/main/java/app/gatolana/mobile/data/SolanaRpcClient.kt`<br>`app/src/main/java/app/gatolana/mobile/data/HistoryStore.kt`<br>`app/src/main/java/app/gatolana/mobile/viewmodel/`<br>`app/build.gradle.kts`<br>`app/src/main/AndroidManifest.xml`<br>`gradle/libs.versions.toml` | `SeekerWalletManager` (Seeker Connect / MWA 2.0 + FakeWallet), `ProxyApiClient`, `SolanaRpcClient`, `HistoryStore`, navigation & ViewModels, `GateActivity` (`ACTION_PROCESS_TEXT`, `ACTION_SEND`, `solana:` URI, `gatolana://` URI). |
| **Agent 6** | Compose UI | `app/src/main/java/app/gatolana/mobile/ui/` (`theme/SunlitTheme.kt`, `screens/HomeScanScreen.kt`, `screens/TransactionReviewScreen.kt`, `screens/TechnicalDetailsScreen.kt`, `screens/ConfirmationHistoryScreen.kt`, `components/CoinGeckoAttribution.kt`, `components/QrScannerView.kt`) | `SunlitTheme` (`#F5F7FB`, `#FFFFFF`, `#111827`, `#64748B`, `#2457E6`, `#087F5B`, `#A16207`, `#C62828`, `#E2E8F0`), 4 screens, separated Asset Changes / Market Quality / Existing vs Proposal Permissions, CameraX QR scanner, CoinGecko attribution. |
| **Agent 7** | Desktop QR, QA, CI & dApp Store | `worker/public/`<br>`scripts/`<br>`test-vectors/`<br>`.github/workflows/`<br>`dapp-store/`<br>`README.md` | 1-page Desktop QR Companion (`/`, `/privacy`, `/terms`, `/favicon.png`), deterministic `scripts/generate-test-vectors.mjs`, `scripts/verify-apk-no-secrets.mjs`, CI workflows (Gradle + Worker + Release APK + secret scan), `dapp-store/config.yaml`, `README.md`. |

## Integration Rules

1. **Worker entrypoint (`worker/src/index.ts`):** Owned by Integration / Agent 4 during Wave 2 wiring. In Wave 1, Agents 3 & 4 export Hono sub-routers from `worker/src/market/routes.ts`, `worker/src/demo/routes.ts`, `worker/src/proposal/routes.ts`, and `worker/src/seeker/routes.ts`.
2. **No cross-boundary edits:** If Agent 2 needs a Wire/Token-2022 helper from Agent 1, or Agent 6 needs a ViewModel field from Agent 5, consume the frozen contract (`Models.kt`) or open a targeted interface request after Wave 1 unit gates pass.
3. **Zero secrets in Git or APK:** Never commit `.env`, `.dev.vars`, `*.jks`, `*.keystore`, `local.properties`, or API tokens.
