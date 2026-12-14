# Gatolana API & QR Contract (`docs/API_CONTRACT.md`)

**Version:** `v1.1` (synchronized with `worker/src/types.ts` and `app/src/main/java/app/gatolana/mobile/data/Models.kt`)

---

## 1. Core Architectural & Honesty Rules (Amendment v1.1)

1. **Independent On-Chain Verification (No Blind Trust):**
   - QR codes carry **proposal identifiers only**:
     ```text
     gatolana://proposal?multisig=<MULTISIG_PDA>&index=<U64_INDEX>&cluster=<devnet|mainnet-beta>
     ```
   - Android **must** independently fetch and decode on-chain Squads accounts (`Multisig`, `Proposal`, `VaultTransaction`) and Token-2022 mints from Solana RPC, reconstruct amounts/recipients/permissions locally (`verifiedLocallyOnDevice = true`), and validate any transaction bytes before passing to MWA / Seeker Connect.
2. **5 Distinct Amount/Value Measurements (Never Collapsed):**
   - `requestedAmountUi`: Instructed transfer/swap input or output amount decoded from on-chain instruction data.
   - `minimumReceivedUi`: Minimum received when an instruction specifies slippage/min-out.
   - `simulatedReceivedUi`: Only populated when Squads-context simulation legitimately returns valid token balance deltas (`null` otherwise; never inferred).
   - `referenceUsdValue`: `requestedAmountUi * referencePriceUsd` when CoinGecko reference price exists (`null` otherwise).
   - `confirmedReceivedUi`: Populated only after on-chain confirmation (`null` pre-confirmation).
3. **Missing Price Honesty Rule:**
   - Never coerce missing CoinGecko price to `$0.00`.
   - Set `referencePriceUsd = null` and `priceStatusMessage = "Reference price unavailable — unable to estimate received value"`.
4. **Devnet vs Mainnet Separation:**
   - Devnet demo assets must set `isDevnetDemoAsset = true`. Any Mainnet price reference shown alongside a Devnet transfer (e.g., SOL/USDC reference) must explicitly set `marketReferenceCluster = "mainnet-beta"` and be labeled as Mainnet reference data.
5. **Permission Separation & Transfer Category:**
   - Separate `existingTokenPermissions` (e.g. `MintAuthority`, `FreezeAuthority`, `TransferFeeConfig`, `PermanentDelegate`, `DefaultAccountState`) from `proposalPermissionChanges` (e.g. `Approve`, `SetAuthority`).
   - Differentiate `TransactionCategory`: `TRANSFER`, `SWAP`, `PERMISSION_CHANGE`, `MULTI_ACTION`, `UNKNOWN`. Never compute an ordinary outgoing transfer as `-100%`.
6. **CoinGecko Attribution:**
   - Every response and UI surface displaying market data includes `attribution = { text: "Data provided by CoinGecko", url: "https://www.coingecko.com" }`.

---

## 2. Standard Error Envelope

All non-2xx JSON errors return:

```json
{
  "ok": false,
  "error": {
    "code": "INVALID_REQUEST",
    "message": "Human-readable error description",
    "retryable": false,
    "details": {
      "field": "judgeWallet"
    }
  }
}
```

Common `code` values: `INVALID_REQUEST`, `RATE_LIMITED`, `NOT_FOUND`, `DEVNET_ONLY_VIOLATION`, `RPC_UNAVAILABLE`, `MARKET_DATA_UNAVAILABLE`, `PROVISIONING_FAILED`, `NOT_IMPLEMENTED`.

---

## 3. Endpoints

### 3.1 `GET /health`
Health and capability probe for Android and Desktop Companion.
- **Response `200 OK` (`HealthResponse`):**
```json
{
  "ok": true,
  "service": "gatolana-worker",
  "version": "0.1.0",
  "clusterDefault": "devnet",
  "marketDataTier": "keyless",
  "demoProposerConfigured": false,
  "timestampIso": "2026-12-14T16:40:00.000Z"
}
```

### 3.2 `POST /v1/demo/session`
Creates or resumes a per-judge Devnet Squads v4 2-of-2 Demo Vault session (`[DemoProposer, JudgeWallet]`).
Worker must verify `genesisHash === DEVNET_GENESIS_HASH` and enforce per-IP + per-wallet rate limits.
- **Request (`CreateDemoSessionRequest`):**
```json
{
  "judgeWallet": "Base58Pubkey",
  "cluster": "devnet"
}
```
- **Response `200 OK` / `202 Accepted` (`DemoSessionStatus`):**
```json
{
  "ok": true,
  "sessionId": "demo_abc123",
  "cluster": "devnet",
  "judgeWallet": "Base58Pubkey",
  "demoProposerWallet": "Base58Pubkey",
  "multisigPda": "Base58Pubkey",
  "vaultPda": "Base58Pubkey",
  "stage": "READY_FOR_JUDGE",
  "ready": true,
  "proposals": [
    {
      "label": "PROPOSAL_A_TRAP",
      "title": "Token-2022 Transfer & Delegate Trap",
      "transactionIndex": "1",
      "proposalPda": "Base58Pubkey",
      "vaultTransactionPda": "Base58Pubkey",
      "qrUri": "gatolana://proposal?multisig=...&index=1&cluster=devnet",
      "recommendedAction": "REJECT"
    },
    {
      "label": "PROPOSAL_B_CLEAN",
      "title": "Clean Devnet SOL Transfer",
      "transactionIndex": "2",
      "proposalPda": "Base58Pubkey",
      "vaultTransactionPda": "Base58Pubkey",
      "qrUri": "gatolana://proposal?multisig=...&index=2&cluster=devnet",
      "recommendedAction": "APPROVE_AND_EXECUTE"
    }
  ],
  "fundingSignatures": ["5x..."],
  "errorMessage": null,
  "createdAtIso": "2026-12-14T16:40:00.000Z",
  "updatedAtIso": "2026-12-14T16:40:15.000Z"
}
```
`stage` values (`DemoProvisionStage`): `SESSION_CREATED`, `MULTISIG_CREATED`, `VAULT_FUNDED`, `DEMO_ASSETS_READY`, `PROPOSALS_CREATED`, `PROPOSALS_ACTIVATED`, `FIRST_VOTES_CONFIRMED`, `READY_FOR_JUDGE`, `FAILED`.
`ready` MUST be `false` until `stage === "READY_FOR_JUDGE"`.

### 3.3 `GET /v1/demo/status/:sessionId`
Polls recoverable provisioning progress for a Devnet demo session.
- **Response `200 OK`:** `DemoSessionStatus`.

### 3.4 `GET /v1/review/token/:mint`
Read-only token inspection (P0 Mainnet Market Quality + Token-2022/SPL permissions). Supports Mobile Gate (`ACTION_PROCESS_TEXT` / `ACTION_SEND`) and Token Lookup.
- **Query Params:** `cluster` (`mainnet-beta` default or `devnet`).
- **Response `200 OK` (`TokenReviewResponse`):**
  - `ok: true`
  - `mint: string`
  - `cluster: "devnet" | "mainnet-beta"`
  - `decimals: number | null`
  - `tokenProgram: "spl-token" | "token-2022" | "unknown"`
  - `existingTokenPermissions: PermissionItem[]`
  - `marketQuality: MarketQualityInfo`
  - `warnings: string[]`
  - `attribution: CoinGeckoAttribution`

### 3.5 `POST /v1/review/proposal`
Server-assisted market enrichment + fallback summary for a Squads proposal. Android uses this for CoinGecko market context and cross-checks against its own independent on-chain `NormalizedReviewModel`.
- **Request (`ProposalReviewRequest`):**
```json
{
  "multisigPda": "Base58Pubkey",
  "transactionIndex": "1",
  "cluster": "devnet",
  "memberWallet": "Base58Pubkey"
}
```
- **Response `200 OK` (`ProposalReviewResponse`):**
```json
{
  "ok": true,
  "review": { "...": "NormalizedReviewModel (verifiedLocallyOnDevice: false)" }
}
```

### 3.6 `GET /v1/market/tokens`
Batch CoinGecko / GeckoTerminal market quality lookup.
- **Query Params:** `mints` (comma-separated mint addresses, max 30).
- **Response `200 OK` (`MarketTokensResponse`):**
  - `ok: true`
  - `tier: "keyless" | "pro"`
  - `tokens: Record<string, MarketQualityInfo>`
  - `attribution: CoinGeckoAttribution`

### 3.7 `POST /v1/proposal/build-vote`
Builds an unsigned Squads v4 vote (and optionally combined execute) transaction as base64 wire bytes. Android MUST deserialize and validate every instruction, `multisigPda`, `transactionIndex`, and `action` locally before submitting to MWA.
- **Request (`BuildVoteRequest`):**
```json
{
  "multisigPda": "Base58Pubkey",
  "transactionIndex": "2",
  "memberWallet": "Base58Pubkey",
  "action": "APPROVE",
  "includeExecute": true,
  "cluster": "devnet"
}
```
`action`: `"APPROVE" | "REJECT" | "CANCEL" | "EXECUTE"`.
- **Response `200 OK` (`BuildVoteResponse`):**
```json
{
  "ok": true,
  "cluster": "devnet",
  "multisigPda": "Base58Pubkey",
  "proposalPda": "Base58Pubkey",
  "transactionIndex": "2",
  "action": "APPROVE",
  "includesExecute": true,
  "unsignedTransactionBase64": "AQAB...",
  "serializedByteLength": 412,
  "recentBlockhash": "Base58Blockhash",
  "lastValidBlockHeight": 310000000
}
```

### 3.8 `GET /v1/seeker/verify`
Mainnet read-only SGT (Seeker Genesis Token) and SKR verification. Explicitly separates all 4 identity properties (Amendment v1.1 / Section 2.4).
- **Query Params:** `wallet` (Base58 pubkey, required).
- **Response `200 OK` (`SeekerVerifyResponse`):**
```json
{
  "ok": true,
  "wallet": "Base58Pubkey",
  "cluster": "mainnet-beta",
  "ownsValidSgt": false,
  "sgtMint": null,
  "sgtGroupAddress": "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te",
  "skrBalanceUi": null,
  "walletConnectedViaMwa": true,
  "deviceRunningAppLabel": "Reported only by Android client — not verifiable by RPC",
  "signingKeyHardwareOrigin": "Unknown via RPC — requires wallet attestation",
  "checkedAtIso": "2026-12-14T16:40:00.000Z"
}
```

### 3.9 `GET /.well-known/assetlinks.json`
Android Digital Asset Links verification for `app.gatolana.mobile` (MWA identity & App Links). Returns `application/json` array with `package_name: "app.gatolana.mobile"` and configured release `sha256_cert_fingerprints`.

### 3.10 `GET /privacy` and `GET /terms`
HTML pages describing Gatolana's non-custodial architecture, Devnet demo isolation, CoinGecko attribution, and zero-key storage guarantees (required for Solana dApp Store submission).
