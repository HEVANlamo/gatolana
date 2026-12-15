# Gatolana — Defects Found & Fixed

Total defects identified via live emulator inspection and resolved in this QA pass: **9** (5 P0, 4 P1).

---

## P0 Fixes

### 1. Black text on blue filled buttons (`SunlitTheme.kt`, `HomeScanScreen.kt`, `TransactionReviewScreen.kt`)
- **Observed (`before/02_home_bottom.png`, initial `after/06`):** `Restart Devnet Demo Session` and `Approve & Execute` rendered dark `#111827` text on `#2457E6` blue backgrounds.
- **Root cause:** `SunlitTypography` hardcoded `color = SunlitPalette.TextPrimary` on `bodyLarge`, `bodyMedium`, `labelLarge`, and `labelMedium`. Material 3 `Button` merges `LocalTextStyle` (`bodyLarge`) with `labelLarge`, overriding `LocalContentColor` (`Color.White`).
- **Fix:** Removed hardcoded `color` from `bodyLarge`, `bodyMedium`, `labelLarge`, and `labelMedium` in `SunlitTheme.kt` and added explicit `Color.White` / `SunlitPalette.Critical` styling on action buttons.
- **Verified:** `after/04_home_demo_ready.png`, `after/05_proposal_a_top.png`, `after/08_proposal_b_top.png`.

### 2. Raw 44-character mint & delegate addresses inside Proposal UI (`IndependentVerificationGate.kt`, `ReviewCards.kt`, `TransactionReviewScreen.kt`)
- **Observed (`before/03_review_tab.png`, `before/05_review_mid.png`, `before/06_review_bottom.png`):**
  - Asset card displayed `Hk7x2...u7q6` and `1000 Hk7x2...u7q6` instead of a readable token name.
  - Permission detail dumped two raw 44-char base58 pubkeys and `raw amount 500000000` inline, plus repeated `Mint` and `Authority / Delegate` rows on every item.
  - Header card exposed `Multisig PDA`, `Proposal #1`, `MULTI_ACTION`, `Proposal: EXECUTED`, `Exec: EXECUTED`, and a redundant summary paragraph.
- **Fix:**
  - Added human-readable token naming (`Demo token` / `Unverified token` when symbol is absent).
  - Rewrote all permission descriptions in plain financial English (`Spender approval`, `Permanent delegate active`, `Transfer fee (5%)`).
  - Simplified `TransactionReviewScreen` header to `Proposal #N` + cluster badge + plain approval status (`1 of 2 approvals`).
  - Simplified `AssetChangesCard` to banking-style `You send` / amount / USD reference / `To`, showing optional `Minimum received` / `Simulated` / `Confirmed` rows only when populated.
  - Preserved all low-level PDAs, addresses, `ExtensionType` tags, and raw JSON inside `TechnicalDetailsScreen.kt`.
- **Verified:** `after/05_proposal_a_top.png`, `after/08_proposal_b_top.png`, `after/10_technical_after.png`.

### 3. Urgent permission risks buried below empty Market Data on high-risk proposals (`TransactionReviewScreen.kt`)
- **Observed (`before/03_review_tab.png`, `before/05_review_mid.png`):** On Proposal A, users had to scroll past 4 empty `Unavailable` market tiles before seeing `Spender approval (CRITICAL)`.
- **Fix:** Automatically order `Risks & permissions` directly below `Assets` whenever a proposal modifies permissions or carries `HIGH`/`CRITICAL` risks, and deduplicate the top `Risks` warning card so permissions are never printed twice.
- **Verified:** `after/05_proposal_a_top.png` shows `1000 Demo token` and `Spender approval (CRITICAL)` above the fold with zero scrolling.

### 4. Four empty `Unavailable` tiles for unlisted Devnet demo tokens (`ReviewCards.kt`)
- **Observed (`before/05_review_mid.png`):** Unlisted Devnet Token-2022 mints rendered 4 large tiles all saying `Unavailable`, plus duplicated mint strings on 2 lines.
- **Fix:** When all 4 market metrics are null, hide the empty 2x2 grid and render a single honest notice (`Reference price unavailable — not listed on CoinGecko`) with clickable CoinGecko attribution.
- **Verified:** `after/06_proposal_a_bottom.png`.

### 5. Top status-bar overlap & tall bottom navigation bar gap (`MainActivity.kt` — verified from commit `3c1ab8f5`)
- **Observed (`before/01_home_top.png`):** Top `Gatolana` bar overlapped clock and status icons; bottom nav left excessive whitespace.
- **Fix:** Verified `WindowInsets.safeDrawing` + explicit light `SystemBarStyle` + compact `64.dp` `GatolanaBottomBar` + removed redundant `.navigationBarsPadding()` on `DecisionActionBar`.
- **Verified:** `after/01_home_top.png`, `after/05_proposal_a_top.png`.

---

## P1 Fixes

### 6. Raw enum strings in Demo Session & Proposal Launchers (`HomeScanScreen.kt`)
- Replaced `READY_FOR_JUDGE` with `Ready`, hid raw `Multisig PDA` / `Vault PDA` rows on Home, and updated proposal cards to `High risk` (`Token transfer & spender approval`) and `Standard` (`Send 0.05 SOL`).
- **Verified:** `after/04_home_demo_ready.png`.

### 7. Raw enum pills & query-string link text in History (`ConfirmationHistoryScreen.kt`)
- Replaced `APPROVE_AND_EXECUTE` -> `Approved & executed`, `INSPECT` -> `Token check`, hid meaningless `IDLE` badges on read-only checks, and cleaned `View on Solana Explorer (?cluster=devnet)` -> `View on Explorer`.
- **Verified:** `after/07_proposal_a_rejected_confirmed.png`, `after/09_proposal_b_approved_confirmed.png`.

### 8. Raw ISO timestamp on Home CoinGecko footer (`CoinGeckoAttribution.kt`)
- Removed `Reference snapshot: 2026-12-15T06:24:13.230Z` clutter from Home while keeping `Data provided by CoinGecko` + `Pro API` badge clickable.
- **Verified:** `after/04_home_demo_ready.png`.

### 9. Hardware origin neutral presentation (`HomeScanScreen.kt`)
- Verified `Hardware origin` renders `Not verifiable via RPC` in neutral gray (`after/03_wallet_signing_key_expanded.png`).
