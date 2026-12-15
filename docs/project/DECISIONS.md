# Gatolana — Architectural Decision Records (ADR)

## ADR-001: Browser-First Consumer Production Home & Removal of Demo Clutter (v2.2.0)

- **Decision:** Make `Browser` the default launch destination with a 4-tab compact (`64.dp`) bottom bar (`Browser` | `Scan` | `History` | `Wallet`) and top-right `Settings`. Remove all hackathon demo banners (`Try demo ->`, top-right `Demos` pill, `Demo dApp` shortcut) from the production Home surface and house Devnet verification cleanly under **Settings -> Devnet test mode** (and **Developer Tools -> Test Scenarios** in debug builds).
- **Rationale:** Real users expect a calm, fast Solana browser and review tool—not promotional banners or simulated attack widgets—while judges and testers still retain clean opt-in Devnet verification in Settings.

---

## ADR-002: Direct In-App Regular Website Routing & Removal of External-Browser Handoff (v2.2.0)

- **Decision:** When Gatolana holds Android `ROLE_BROWSER`, all non-suspicious regular websites (`NORMAL` / `UNKNOWN`) unconditionally open directly inside Gatolana Browser (`MainActivity` Browser tab) with zero warning prompts. The external-browser toggle and browser picker have been removed from **Settings** and routing (`BrowserRouterActivity` and `GateActivity`), and any legacy persisted `"EXTERNAL_BROWSER"` preference resolves to `RegularWebsiteBehavior.INSIDE_GATOLANA`.
- **Security Precedence Preserved:** `BLOCKLISTED` / `SUSPICIOUS` links still route to `GateActivity`'s translucent warning sheet, `TOKEN_LINK` / `POOL_LINK` / `SOLANA_PAY` / `SQUADS_PROPOSAL` / `RAW_TX` still route to `GateActivity`'s review sheet, and tapping `Continue to website` or `Continue anyway` opens directly inside Gatolana Browser once without triggering a duplicate sheet.
- **Rationale:** Handing regular websites back off to Chrome or another external browser while Gatolana holds `ROLE_BROWSER` caused confusing redirect loops and non-working link paths during real-world usage and link testing, whereas opening directly inside Gatolana Browser works reliably every time.

---

## ADR-003: Honest Minimal Custom Tabs Support (`GatolanaCustomTabsService`) Without Overclaiming (v2.2.0)

- **Decision:** Add `androidx.browser:browser` and register `GatolanaCustomTabsService` (`android.support.customtabs.action.CustomTabsService`) plus `CustomTabsIntent.EXTRA_SESSION` handling in `BrowserRouterActivity`, advertising only genuinely supported capabilities.
- **Rationale:** Enables standard Custom Tabs eligibility where Android/calling apps respect the `ROLE_BROWSER` provider, while remaining strictly honest about closed in-app browsers and never using `AccessibilityService` or `SYSTEM_ALERT_WINDOW`.

---

## ADR-004: `UnifiedUrlRouter` as Single Source of Truth + Strict Precedence Invariant (v2.2.0)

- **Decision:** Route every URL/host entry point (`BrowserRouterActivity`, `GateActivity`, `ProtectedBrowserScreen`, `AppViewModel`, QR scanner, `ACTION_SEND`, `ACTION_PROCESS_TEXT`) through one shared `UnifiedUrlRouter` wrapping `LocalDomainAnalyzer` + `GateIntentParser`, and remove duplicate host fallback classifiers.
- **Precedence Invariant:** `BLOCKLISTED > SUSPICIOUS > TOKEN_LINK / POOL_LINK > KNOWN_DOMAIN > NORMAL / UNKNOWN`. Security warnings always win; a listed Web3 domain never exempts a token or transaction from review.
- **Worker Parity:** Align Worker `/v1/guard/domain` with Android `LocalDomainAnalyzer` for `www.` normalization, `drainer-demo.example` blocklist parity, multi-signal Seeker/SKR claim/airdrop lures (`seeker-claim-airdrop.example` -> `SUSPICIOUS`, never triggered on a single word alone), and `400 PRIVACY_HOST_ONLY` for full URLs.

---

## ADR-005: Account-Type-Aware `solscan.io/account/<ADDRESS>` On-Chain Mint Check (v2.2.0)

- **Decision:** Classify `solscan.io/account/<ADDRESS>` (and `explorer.solana.com/address/<ADDRESS>`) with `verifyAccountType = true` so `TokenResultSheet` inspects the on-chain account owner (`TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA` or `TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb`) before rendering token mint metadata.
- **Rationale:** Solscan `/account/` URLs frequently point to ordinary wallets, PDAs, or programs rather than SPL/Token-2022 mints. Verifying on-chain ownership prevents mislabeling a user wallet address as a token mint.

---

## ADR-006: Pre-Navigation + SPA Token Interception With Exact-Once `Continue to website` Guard (v2.2.0)

- **Decision:** Combine pre-navigation interception (`navigateBrowserUrl` / `shouldOverrideUrlLoading`), a lightweight injected SPA navigation observer routed through the existing single-method `@JavascriptInterface postMessage`, and `doUpdateVisitedHistory()` fallback (with automatic `webView.goBack()` on `Go back`), guarded by a scoped one-shot token decision key (`normalizedHost:kind:address:cluster`).
- **Rationale:** Modern Solana frontends (`pump.fun`, `solscan.io`) use Next.js client-side routing that bypasses `shouldOverrideUrlLoading`. The scoped one-shot key ensures `Continue to website` loads the approved token exactly once across `www.`/trailing-slash/tab redirects without re-prompting, while navigating to any different token opens a fresh review sheet.

---

## ADR-007: SKR Exposure & 4-State SGT Verification Without Feature Gating (v2.2.0)

- **Decision:** Integrate official SKR (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals) into Wallet Exposure, Transaction Review, and Fake Token Detection, and display all 4 honest Mainnet SGT states (`Verified`, `No SGT found`, `Unable to verify`, `Mainnet data unavailable`) for Group `GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te` with neutral `Hardware origin: Not verifiable via RPC`.
- **Rationale:** Provides meaningful value for Solana Seeker users without paywalling or gating core security review features behind SGT or SKR ownership.

---

## ADR-008: Defer P2 Optional SGT Community Reports Beyond v2.2.0

- **Decision:** Keep **Optional SGT Community Reports (P2)** strictly as `Research / Post-P1 (Not shipped in v2.2.0)`—do not ship unvalidated public reporting endpoints or UI submission flows in v2.2.0.
- **Rationale:** Unmoderated crowdsourced phishing reports create severe false-positive and griefing risks. Safe rollout requires signed SGT message attestation, replay prevention, quorum scoring, per-SGT rate limits, and triage/appeals infrastructure.

---

## ADR-009: Hostname-Only Privacy Guard & Zero Accessibility/Overlay Scope Lock

- **Decision:** Maintain strict non-custodial and privacy boundaries: zero `AccessibilityService`, zero `SYSTEM_ALERT_WINDOW`, zero background clipboard or screen scraping, local-first domain evaluation, and bare-hostname-only Worker guard requests (`HTTP 400 PRIVACY_HOST_ONLY` for any URL/path/query/fragment).
- **Rationale:** Protects user browsing privacy, prevents leakage of auth/session tokens in query strings, and keeps the app compliant with Android and Solana dApp Store security policies.
