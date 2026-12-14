# Kế Hoạch Tổng Thể (Bản Pure Kotlin Từ Đầu — VPS Ready) — **Gatolana**

> **Tagline:** *Your laptop proposes. Your Seeker verifies. You decide.*
> **Định vị:** An independent transaction review and approval app for Solana users who manage funds across a laptop and a Seeker.

---

## 1. Thông Số Dự Án (Viết Mới 100%, Không Tái Sử Dụng Code Cũ)

| Thuộc tính | Giá trị chốt |
|---|---|
| **App name** | `Gatolana` |
| **Repository trên VPS** | `/srv/workspace/gatolana` (`main`, GitHub repo riêng tách biệt khỏi Hindsight) |
| **Package ID** | `app.gatolana.mobile` |
| **URI Scheme** | `gatolana://` |
| **Android App (100% Native)** | **Pure Kotlin + Jetpack Compose + Material 3**, scaffold từ template chính thức `npx solana-mobile@latest create` (`kotlin-compose-minimal`), tái hiện phong cách giao diện sáng tối giản (`#F5F7FB` canvas + thẻ kính sáng sạch) bằng Compose thuần |
| **Backend Proxy & Companion** | **Cloudflare Workers (Hono TypeScript)** giữ `MarketDataProvider`, `DemoVault` (`@sqds/multisig`), trang 1-màn **Desktop QR Companion**, `/.well-known/assetlinks.json`, `/privacy`, `/terms` |
| **Network mặc định** | **Solana Devnet** (hiển thị rõ cụm mạng trên mọi màn hình; phân tách minh bạch giữa tài sản Devnet mẫu và giá tham chiếu thị trường) |
| **Quy chuẩn văn phong** | Ngôn ngữ phần mềm thực thụ — mô tả trực tiếp hành vi và số liệu đo thực tế; tuyệt đối không dùng từ khoe khoang kiểu AI |

---

## 1B. Môi Trường Thực Thi Trên VPS `192.168.2.5` (Wave -1 Đã Xác Minh)

Toàn bộ agent `agy1..agy9` chạy trực tiếp trong repo `/srv/workspace/gatolana` trên Ubuntu VPS với hạ tầng dùng chung & cô lập bí mật như sau:

| Thành phần | Đường dẫn / Giá trị đã xác minh | Ghi chú vận hành |
|---|---|---|
| **Workspace dùng chung** | `/srv/workspace/gatolana` | Group `agypool`, `setgid 2775` + POSIX ACL mặc định (`g:agypool:rwX`) + `git core.sharedRepository = group` |
| **Node.js & npm** | `node v22.14.0`, `npm 10.9.2` | Dùng trực tiếp cho `npx solana-mobile@latest create`, `worker/`, `wrangler`, `test-vectors/` |
| **JDK 17** | `JAVA_HOME=/opt/android-tools/jdk-17` (Temurin `17.0.21.1`) | Đã symlink `java`, `javac`, `keytool` vào `/usr/local/bin` |
| **Android SDK** | `ANDROID_HOME=/opt/android-tools/android-sdk` | Sẵn `platforms/android-35, 36, 37.0`, `build-tools/35.0.0, 36.0.0, 37.0.0`, `platform-tools/adb`, `cmdline-tools/latest`, quyền ghi nhóm `agypool` |
| **Gradle Cache dùng chung** | `GRADLE_USER_HOME=/opt/gradle-home` | Tránh mỗi agent tự tải lại wrapper/dependencies |
| **KVM** | `/dev/kvm` có sẵn | Hỗ trợ tăng tốc phần cứng nếu cần |
| **GitHub Push Auth** | `git@github.com:HEVANlamo/gatolana.git` + `~/.ssh/gatolana_deploy_ed25519` (đã chép cho `vpsadmin`, `root`, `agy1..9`) | `core.sshCommand` cấu hình sẵn và đã xác thực push lên `origin/main`; cô lập hoàn toàn khỏi `hindsight-seeker` |
| **Cloudflare Deploy Auth** | `/opt/agy-pool/keys/gatolana-cf.env` (`chmod 640 root:agypool`, ngoài Git) | Đã nạp & xác thực token (`Workers Scripts` + `Workers KV Storage` = OK); `pool_server.py` tự nạp env khi `cwd` nằm trong `/srv/workspace/gatolana` (`wrangler` dùng qua `npx` trong `worker/`) |
| **CoinGecko & Demo Secrets** | `/opt/agy-pool/keys/gatolana-coingecko.env` (`chmod 640 root:agypool`, ngoài Git) + `npx wrangler secret put` | Đã xác thực gói Analyst Pro (`500 RPM`, `500,000 calls/tháng` trên `pro-api.coingecko.com`). Khi deploy `worker/`, agent pipe `COINGECKO_API_KEY` từ file env này vào `npx wrangler secret put COINGECKO_API_KEY` (không in ra log, tuyệt đối không ghi vào APK, `.env` trong Git hay `wrangler.toml`) |
| **Ranh giới VPS vs Máy Windows / Seeker thật** | **VPS:** Build Kotlin/Gradle, chạy JUnit byte-vector tests, build Debug/Release APK (`arm64` + `x86_64`), chạy Worker Vitest, `npx wrangler deploy`, `verify-apk-no-secrets.mjs`, `git push`.<br>**Windows PC / Seeker:** Cài APK build từ VPS (hoặc GitHub Actions) lên Android Emulator + `FakeWallet` / Seeker để QA tương tác UI, chụp 4 screenshots thật và quay video demo ≤ 3 phút. | Không giả lập thao tác chạm UI/screenshots nếu chưa thực hiện trên máy/thiết bị thật |

---

### Kiến trúc sản phẩm thống nhất (Co-Signer chủ đạo + Mobile Gate bổ trợ)

```text
                        GATOLANA (Pure Kotlin)
         Review Solana transactions before signing
                           │
           ┌───────────────┴───────────────┐
           │                               │
   Desktop QR / Proposal            Mobile Gate Input
   (Squads v4 2-of-2)               (Process Text / Share / QR / solana:)
           │                               │
           └───────────────┬───────────────┘
                           ▼
             TRANSACTION VALUE REVIEW
       ┌───────────────────┼───────────────────┐
       ▼                   ▼                   ▼
 Asset Changes      Market Quality      Permission Changes
 (Out / In / USD)   (CoinGecko Data)    (SPL / Token-2022)
       │                   │                   │
       └───────────────────┴───────────────────┘
                           ▼
                    USER DECISION
         Approve / Reject (Seeker Connect / MWA 2.0)
                           ▼
                CONFIRMATION & HISTORY
         Proposal status · Signature · Explorer
```

---

## 2. Đặc Tả Kỹ Thuật Bắt Buộc (Đáp Ứng 100% Tiêu Chuẩn P0)

### 2.1. Per-Session Devnet Demo Vault Cho Giám Khảo (P0)
Vì `proposal_vote` của Squads v4 kiểm tra tư cách thành viên có quyền `Vote` trên multisig, mỗi giám khảo cài APK với ví `FakeWallet` mới phải có một phiên Vault riêng:
1. Giám khảo mở app → bấm **Connect Wallet** (`FakeWallet` hoặc ví Devnet qua MWA / Seeker Connect).
2. Bấm **`Start Devnet Demo Session`** trên màn Home.
3. Cloudflare Worker (giữ `DEMO_PROPOSER` tách biệt hoàn toàn, kiểm tra bắt buộc `genesisHash === DEVNET_GENESIS_HASH`, giới hạn rate-limit theo IP & ví) thực hiện:
   - Tạo **Squads v4 Multisig 2-of-2 thật trên Devnet** gồm:
     - `Member 1`: `DemoProposer` (`Initiate`, `Vote`, `Execute`)
     - `Member 2`: `JudgeWallet` (`Vote`, `Execute`)
   - Cấp đủ phí Devnet SOL tối thiểu cho ví giám khảo nếu số dư bằng 0, sau đó tạo sẵn **2 Proposal thật trên Devnet**:
     - **Proposal A (Rủi ro / Bẫy mẫu):** Giao dịch tương tác với một **Token-2022 Devnet mint** có thật trên chuỗi mang `Mint Authority = Active`, `TransferFeeConfig = 5%`, `PermanentDelegate = Active`, hoặc chênh lệch giá trị rõ rệt *(gắn nhãn minh bạch `Devnet demo mint`, không giả mạo giá mainnet như dữ liệu thật)*.
     - **Proposal B (Giao dịch sạch):** Chuyển Devnet SOL / test token hợp lệ tới địa chỉ nhận rõ ràng, không thay đổi quyền hạn.
4. Giám khảo tự đọc màn `Transaction Review`, ký **`Reject`** cho Proposal A và **`Approve`** (+ `Execute`) cho Proposal B ngay trên `FakeWallet`, rồi bấm mở **Solana Explorer (Devnet)** xác nhận on-chain.

### 2.2. Vòng Đời Đầy Đủ Của Squads v4 Proposal (P0)
Mô hình hóa đầy đủ bằng Kotlin `enum class ProposalLifecycleState`:
- `VAULT_TRANSACTION_CREATED` → `PROPOSAL_ACTIVE` → `THRESHOLD_REACHED` (`APPROVED`) → `TIMELOCK_PENDING` → `EXECUTABLE` → `EXECUTED`.
- Xử lý rõ các nhánh ngoại lệ: `REJECTED`, `CANCELLED`, `STALE` (`transactionIndex <= staleTransactionIndex`), `VOTE_ONLY_MEMBER` (không có quyền `Execute`), `USER_CANCELLED`, `CONFIRMATION_UNKNOWN`.
- Chỉ gộp `proposalApprove` + `vaultTransactionExecute` vào 1 transaction khi phiếu hiện tại đủ `threshold`, `timelock == 0`, ví có quyền `Execute` và kích thước ≤ 1,232 bytes; ngược lại thực hiện rõ ràng 2 bước.

### 2.3. Kiến Trúc Decoder Thuần Kotlin + Kiểm Chứng Chéo Byte-Vector (P0)
Tách biệt hoàn toàn Wire Message Decoder khỏi Squads Account Decoder trong `app/src/main/java/app/gatolana/mobile/solana/`:

```text
app/src/main/java/app/gatolana/mobile/solana/
├── wire/
│   ├── CompactU16.kt                  # Giải mã độ dài chuẩn Solana
│   ├── LegacyMessageDecoder.kt        # Legacy wire transaction
│   └── VersionedMessageDecoder.kt     # Versioned v0 wire transaction + ALT lookups
├── squads/
│   ├── MultisigAccountDecoder.kt      # Borsh decoder: threshold, members, timelock, staleIndex
│   ├── ProposalAccountDecoder.kt      # Borsh decoder: status, approved/rejected/cancelled
│   ├── VaultTransactionDecoder.kt     # Đọc đủ header: discriminator (8), multisig (32), creator (32),
│   │                                  # index (u64), bump (u8), vaultIndex (u8), vaultBump (u8),
│   │                                  # ephemeralSignerBumps (Vec<u8>), rồi mới tới message
│   └── VaultMessageDecoder.kt         # Giải mã VaultTransactionMessage (Squads format riêng)
├── token2022/
│   └── Token2022Inspector.kt          # Đọc Mint (82B) + AccountType (byte 165) + TLV (u16 type, u16 len)
└── review/
    ├── InstructionResolver.kt         # Resolve static keys + ALT accounts (bỏ 56B ALT header)
    ├── AssetChangeAnalyzer.kt         # Bóc tách Transfer, TransferChecked, Burn, CloseAccount
    ├── PermissionAnalyzer.kt          # Bóc tách Approve, SetAuthority & Token-2022 extensions
    └── TransactionReviewBuilder.kt    # Hợp nhất thành NormalizedReviewModel cho UI
```

**Cơ chế chống sai byte 100% khi viết bằng Kotlin:**
- Worker TypeScript (`@sqds/multisig` + `@solana/spl-token`) xuất bộ **fixture nhị phân thật** (`multisig.bin`, `proposal.bin`, `vault_tx.bin`, `token2022_mint.bin`) vào `test-vectors/`.
- JUnit test trên Kotlin đọc đúng các file `.bin` đó để kiểm chứng từng trường giải mã khớp **100% từng byte** với SDK chính thức của Squads & SPL!

**Bảng mã `ExtensionType` Token-2022 chuẩn (`spl_token_2022::extension::ExtensionType`):**

| Extension | Numeric Tag chuẩn | Ghi nhận trong Permission Changes |
|---|---:|---|
| `TransferFeeConfig` | `1` | Hiển thị chính xác `%` transfer fee và `maximumFee` |
| `DefaultAccountState` | `6` | Cảnh báo nếu trạng thái mặc định là `Frozen (2)` |
| `NonTransferable` | `9` | Token bị khóa chuyển nhượng sau khi nhận |
| `PermanentDelegate` | `12` | Bên thứ 3 có quyền chuyển hoặc đốt số dư trong ví |
| `TransferHook` | `14` | Gọi chương trình ngoài mỗi lần chuyển token |
| `MetadataPointer` | `18` | Tham chiếu metadata / hỗ trợ xác minh SGT |
| `TokenGroup` | `21` | Thông tin nhóm token |
| `TokenGroupMember` | `23` | Kiểm tra thành viên nhóm SGT (`GT22s...f99Te`) |

### 2.4. Nguyên Tắc Trung Thực Về Simulation, CoinGecko & SGT (P0)
- **Tách rõ 5 đại lượng — không gộp thành 1 con số chắc chắn:**
  - `Requested amount` · `Minimum received` · `Simulated received` (chỉ hiển thị khi simulation ngữ cảnh Squads hợp lệ, không giả định RPC luôn trả `preTokenBalances`/`postTokenBalances`) · `CoinGecko reference` · `Confirmed received`.
- **Thiếu dữ liệu giá:** Không bao giờ hiện `Not tracked by CoinGecko → $0.00`. Luôn hiện **`Reference price unavailable — unable to estimate received value`**. Không bao giờ xem "có mặt trên CoinGecko" đồng nghĩa với "an toàn".
- **Phân biệt 4 thuộc tính SGT / Thiết bị:** (1) Ví sở hữu SGT hợp lệ, (2) Ví đang kết nối MWA, (3) Thiết bị đang chạy app, (4) Nguồn gốc phần cứng của khóa ký.
- **Khôi phục tài sản (Recovery):** Ghi rõ 2-of-2 dùng để minh họa rõ ràng; với tài sản thật production khuyến nghị 2-of-3 có khóa phục hồi lạnh độc lập để tránh khóa ví nếu mất laptop hoặc Seeker.

### 2.5. `MarketDataProvider` — CoinGecko Là Lõi, 0 Key Trong APK (P0)
- **Màn hình `Transaction Value Review`** hiển thị 3 khối trung tâm dựa trực tiếp vào CoinGecko:
  - **A. Asset Changes:** Tài sản gửi / nhận, USD tham chiếu, chênh lệch giá trị.
  - **B. Market Quality:** Reference price, Largest pool liquidity, Pool age, 24h volume, Top 10 holder share (khi bật gói Pro/Analyst), recent trades / OHLCV context.
  - **C. Permission Changes:** New delegate, `SetAuthority`, Mint/Freeze authority, Token-2022 transfer fee / permanent delegate.
- **`MarketDataProvider` trên Worker:**
  - Mặc định chạy **keyless** (CoinGecko Public `/simple/price` + GeckoTerminal Public `/networks/solana/tokens/multi`, `/info`, `/ohlcv/hour`, `/trades`, `/search/pools`) qua edge cache.
  - Khi nạp `COINGECKO_API_KEY` bằng `wrangler secret put`, tự động nâng cấp lên **CoinGecko Pro/Analyst** (bổ sung `/top_holders` và hạn mức cao) mà không cần build lại APK.
- **0 key trong APK & Git**, có `.env.example` sạch, chạy script kiểm tra binary APK (`0 matches`), hiển thị `Data provided by CoinGecko` kèm link ở mọi màn hình có dữ liệu.

---

## 3. Phạm Vi Tính Năng (Giữ Sắc — Cắt Sạch Rác)

| Mức | Tính năng | Quyết định |
|---|---|---|
| **P0** | Official `kotlin-compose-minimal` + giao diện sáng sạch (`SunlitTheme`) | **Giữ** |
| **P0** | Seeker Connect / MWA 2.0 + FakeWallet ký thật | **Giữ** |
| **P0** | Squads v4 2-of-2 Devnet + Per-Session Judge Demo Vault | **Giữ** |
| **P0** | Pure Kotlin Decoders (`wire/`, `squads/`, `token2022/` chuẩn tag) + cross-verified byte-vector tests | **Giữ** |
| **P0** | CoinGecko `Transaction Value Review` qua `MarketDataProvider` (keyless → Pro) | **Giữ** |
| **P0** | 4 màn hình: `Home/Scan`, `Transaction Review`, `Technical Details`, `Confirmation/History` | **Giữ** |
| **P0** | Desktop QR Companion (1 trang web tạo/mở proposal → QR) + CameraX QR scanner | **Giữ** |
| **P1** | Mobile Gate không chạy nền: `ACTION_PROCESS_TEXT` (bôi đen mint trong Telegram/X), `ACTION_SEND`, `solana:` URI | **Giữ** |
| **P1** | Bonus Seeker: SGT verification, SKR support, `dapp-store/`, `/.well-known/assetlinks.json`, Release Keystore + 2 APK (`arm64` + `x86_64`) | **Giữ** |
| **P1** | Jupiter swap instruction decoder (chỉ trong phạm vi đã test xác thực) | **Làm nếu kịp** |
| **P2** | Quick Settings Tile, Ed25519 attestation, `.skr` domain | **Hoãn, chỉ làm nếu dư giờ** |
| **CẮT** | ML 1D-CNN/GBT, Live prediction ledger, Auto-Sell, Glance Widget, 120fps chart, FCM, SPL Memo proof, `shortService` (chỉ thêm nếu test thật thấy rớt MWA) | **Cắt bỏ hoàn toàn** |

---

## 4. Cấu Trúc Repo Mới (`/srv/workspace/gatolana`)

```text
/srv/workspace/gatolana/
├── app/                                 # 100% Pure Kotlin + Jetpack Compose (từ kotlin-compose-minimal)
│   ├── src/main/java/app/gatolana/mobile/
│   │   ├── MainActivity.kt              # 4 màn hình: Home/Scan, Review, Technical, History
│   │   ├── GateActivity.kt              # Translucent sheet cho ACTION_PROCESS_TEXT / ACTION_SEND / solana:
│   │   ├── solana/                      # wire/, squads/, token2022/, review/
│   │   ├── data/                        # ProxyApiClient.kt, Models.kt, HistoryStore.kt
│   │   ├── wallet/                      # SeekerWalletManager.kt (Seeker Connect / MWA 2.0)
│   │   └── ui/                          # theme/ (SunlitTheme), screens/, components/ (CoinGeckoAttribution, QrScanner)
│   └── src/test/                        # JUnit byte-vector tests đối chiếu test-vectors/
├── worker/                              # Cloudflare Worker (Hono TS) + Desktop QR Companion
│   ├── src/
│   │   ├── services/marketDataProvider.ts   # Keyless CoinGecko/GeckoTerminal ↔ Pro/Analyst
│   │   ├── services/demoVault.ts            # Per-session Squads v4 Devnet Vault (@sqds/multisig)
│   │   ├── services/proposalService.ts      # Build unsigned Approve/Reject/Execute & read RPC
│   │   ├── services/seekerService.ts        # SGT & SKR mainnet read-only
│   │   └── routes/                          # /health, /v1/demo/*, /v1/review/*, /v1/market/*, /.well-known/assetlinks.json
│   └── public/                          # 1-page Desktop QR Companion + /privacy + /terms + /favicon.png
├── test-vectors/                        # Byte fixtures sinh từ @sqds/multisig & @solana/spl-token cho Kotlin JUnit
├── dapp-store/                          # config.yaml, PRIVACY.md, icon, banner, 4 screenshots thật
├── docs/                                # MASTER_PLAN.md, API_CONTRACT.md, OWNERSHIP.md
├── scripts/                             # verify-apk-no-secrets.mjs, generate-test-vectors.mjs
├── .github/workflows/                   # ci.yml (Gradle test + Worker test + Release APK + secret scan)
├── .env.example                         # 0 secrets
└── README.md
```

---

## 5. Phân Công Song Song 7 AI Agents & Cổng Kiểm Chứng Trên VPS

### Wave 0 — Kiểm Tra Toolchain, Scaffold & Chốt Contract (1 Agent điều phối trên VPS)
1. Xác nhận `node` (`v22.14.0`), `java` (`JAVA_HOME=/opt/android-tools/jdk-17`), `ANDROID_HOME` (`/opt/android-tools/android-sdk`), `GRADLE_USER_HOME` (`/opt/gradle-home`), `wrangler` auth và `git push` trong `/srv/workspace/gatolana`.
2. Scaffold project tại `/srv/workspace/gatolana` bằng `npx solana-mobile@latest create` (`kotlin-compose-minimal`), đổi package sang `app.gatolana.mobile`.
3. Chốt file contract API (`docs/API_CONTRACT.md` + `docs/OWNERSHIP.md` + `worker/src/types.ts` + `app/.../data/Models.kt`) và sinh bộ binary `test-vectors/` từ `@sqds/multisig` + `@solana/spl-token` để 7 Agent chạy song song **không lệch 1 byte và không conflict file**.

### Wave 1 — 7 Agents Chạy Song Song Trong `/srv/workspace/gatolana`

| Agent | Thư mục / Module sở hữu | Đầu ra nghiệm thu |
|---|---|---|
| **Agent 1 (Kotlin Wire & Token-2022)** | `app/.../solana/wire/` + `solana/token2022/` + JUnit | `CompactU16`, `LegacyMessageDecoder`, `VersionedMessageDecoder`, `Token2022Inspector` (đúng tag `1,6,9,12,14,18,21,23`) pass 100% `test-vectors/` |
| **Agent 2 (Kotlin Squads & Review)** | `app/.../solana/squads/` + `solana/review/` + JUnit | `MultisigAccountDecoder`, `ProposalAccountDecoder`, `VaultTransactionDecoder`, `VaultMessageDecoder`, `InstructionResolver`, `AssetChangeAnalyzer`, `PermissionAnalyzer`, `TransactionReviewBuilder` pass 100% `test-vectors/` |
| **Agent 3 (Worker MarketDataProvider)** | `worker/src/services/marketDataProvider.ts`, `cache.ts` + Vitest | Keyless CoinGecko + GeckoTerminal mặc định, drop-in Pro/Analyst qua secret, chuẩn `Reference price unavailable`, caching & rate limit |
| **Agent 4 (Worker Squads Demo & Routes)** | `worker/src/services/demoVault.ts`, `proposalService.ts`, `seekerService.ts`, routes + Vitest | Per-Session Devnet Demo Vault (`[DemoProposer, JudgeWallet]`), tạo 2 proposal thật (bẫy Token-2022 + chuyển sạch), build unsigned Approve/Reject/Execute, SGT/SKR, `assetlinks.json` |
| **Agent 5 (Kotlin Wallet, Data & Gate Intents)** | `app/.../wallet/`, `data/`, `GateActivity.kt`, `AndroidManifest.xml` | `SeekerWalletManager` (Seeker Connect / MWA 2.0 + FakeWallet), `ProxyApiClient`, `HistoryStore`, `GateActivity` (`ACTION_PROCESS_TEXT`, `ACTION_SEND`, `solana:`) |
| **Agent 6 (Kotlin Compose UI — 4 Màn Hình)** | `app/.../ui/` (`SunlitTheme`, `HomeScanScreen`, `TransactionReviewScreen`, `TechnicalDetailsScreen`, `ConfirmationHistoryScreen`, `QrScanner`) | Đủ 4 màn hình gọn sạch theo giao diện sáng, hiển thị tách bạch Asset Changes / Market Quality / Permission Changes, đầy đủ `Data provided by CoinGecko` |
| **Agent 7 (Desktop QR Companion, CI & dApp Store)** | `worker/public/`, `.github/workflows/`, `scripts/`, `dapp-store/`, `README.md` | 1-page Desktop QR Companion tạo/mở proposal ra QR, CI build APK (`arm64` + `x86_64`) + `verify-apk-no-secrets.mjs`, `dapp-store/config.yaml`, khung README chuẩn rubric |

### Wave 2 — Tích Hợp & Cổng Go / No-Go
- **Trên VPS (`/srv/workspace/gatolana`):** Chạy `./gradlew testDebugUnitTest assembleDebug` + `npm test` (Worker), chạy `npx wrangler deploy` (tự nhận env từ `/opt/agy-pool/keys/gatolana-cf.env`), xác thực live Worker endpoints, push nhánh lên GitHub.
- **Trên Windows PC / thiết bị Android + `FakeWallet` (cài APK build từ VPS hoặc GitHub Actions):** Vượt **🚦 CỔNG GO / NO-GO**:
  1. Connect `FakeWallet` mới hoàn toàn.
  2. Bấm `Start Devnet Demo Session` → tạo Vault 2-of-2 thật với ví giám khảo làm Member 2.
  3. Mở Proposal A (bẫy Token-2022) → xem `Transaction Value Review` → ký **`Reject`** qua MWA → kiểm chứng trên Solana Explorer.
  4. Mở Proposal B (sạch) → ký **`Approve`** (+ `Execute`) qua MWA → kiểm chứng trên Solana Explorer.
  5. Test Quét QR từ Desktop Companion & Mobile Gate (`ACTION_PROCESS_TEXT` / `ACTION_SEND`).

> [!WARNING]
> **Quy tắc Cổng Go / No-Go:** Nếu bước ký Squads v4 gặp trục trặc khó gỡ ở Wave 2, tập trung sửa dứt điểm `createVault` + `proposalApprove`/`proposalReject` trước khi chạm bất kỳ tính năng P1/P2 nào; trường hợp bất khả kháng mới fallback theo Thứ tự ưu tiên A → B → C trong Amendment v1.1 và nêu trung thực trong README.

### Wave 3 — Release Signing, Clean-Install QA, Video & Nộp Bài
- **Keystore & Build trên VPS (hoặc CI):** Sinh **Release Keystore thật** (lưu ngoài repo tại `/opt/agy-pool/keys/` hoặc GitHub Secrets, tuyệt đối không commit), cập nhật `SHA-256` vào `/.well-known/assetlinks.json` và deploy lại Worker; build 2 bản Signed Release APK (R8 minify ~5–8 MB): `gatolana-arm64.apk` và `gatolana-x86_64.apk`, chạy `verify-apk-no-secrets.mjs` xác nhận **`0 secrets`**.
- **QA & Media trên Windows PC / Seeker:** Xóa trắng Emulator → cài sạch Release APK → test đủ edge cases (mất mạng, RPC lỗi, ví từ chối ký, thiếu giá CoinGecko); chụp 4 screenshots thật, quay video demo ≤ 3 phút (đúng kịch bản chốt câu *"Your laptop proposes. Your Seeker verifies. You decide."*).
- **Phát hành & Nộp bài:** Tạo **GitHub Release** đính kèm 2 APK + `SHA-256` và nộp đủ 8 trường trên Superteam Earn.

---

# GATOLANA — ARCHITECTURE AMENDMENT V1.1

> This amendment supersedes conflicting implementation details in the previous specification.

## P0 Corrections

1. **Independent verification**
   - Android must independently reconstruct the proposal review from on-chain account data.
   - A server-produced unsigned transaction must never be forwarded directly to the wallet without local validation against the reviewed user decision.
   - Prefer local construction of supported Squads voting instructions (`proposalApprove`, `proposalReject`) in Kotlin where practical.
   - QR payloads carry only proposal identifiers (`multisigPda`, `transactionIndex`, `cluster`); asset amounts, permissions, and recipients are reconstructed locally on Android from on-chain account data.
   - Document RPC and backend trust assumptions transparently in `README.md`.

2. **Demo Vault readiness**
   - Provision all required Devnet resources:
     - Demo proposer fees (`DemoProposer`).
     - Judge transaction fees (`JudgeWallet`) where required.
     - Vault assets (`Squads Vault PDA`).
     - Required demonstration token accounts (reusing pre-created Devnet Token-2022 demo mint where appropriate).
     - Active proposals & confirmed first votes.
   - Represent demo provisioning as a recoverable state machine (`SESSION_CREATED → MULTISIG_CREATED → VAULT_FUNDED → DEMO_ASSETS_READY → PROPOSALS_CREATED → PROPOSALS_ACTIVATED → FIRST_VOTES_CONFIRMED → READY_FOR_JUDGE`).
   - Do not report a session as ready until all required proposal conditions are satisfied.

3. **Proposal lifecycle**
   - Keep these state dimensions independent:
     - `ProposalStatus` (`DRAFT, ACTIVE, APPROVED, REJECTED, EXECUTED, CANCELLED, UNKNOWN`)
     - `ExecutionState` (`NOT_APPROVED, TIMELOCK_PENDING, EXECUTABLE, EXECUTED, UNAVAILABLE`)
     - `SubmissionState` (`IDLE, AWAITING_WALLET, SUBMITTED, CONFIRMED, USER_CANCELLED, FAILED, CONFIRMATION_UNKNOWN`)
     - `MemberPermissions` (`canInitiate, canVote, canExecute`)
     - `isStale: Boolean` and `hasVoted: Boolean`
   - Do not treat every stale proposal as unexecutable. Follow exact Squads v4 program rules (proposals approved before becoming stale can still execute).

4. **Transaction categories & Permission separation**
   - Differentiate `TransactionCategory { TRANSFER, SWAP, PERMISSION_CHANGE, MULTI_ACTION, UNKNOWN }`.
   - Never calculate an ordinary outgoing transfer as a `-100%` loss.
   - Separate **Existing token permissions** (e.g., Mint authority active, PermanentDelegate present) from **Changes in this proposal** (e.g., New delegate, Authority changes).

5. **CoinGecko product value**
   - Promote a minimal read-only **Mainnet token inspection flow** (Input / Share / Text mint → Market Quality: liquidity, pool age, 24h volume, top holders, reference price) to **P0**.
   - Demonstrate real CoinGecko market information alongside the Devnet Squads demonstration (including live mainnet market reference for SOL/USDC on Devnet transfers).
   - Always label Devnet assets and Mainnet reference data separately. Never display `Reference price unavailable` as `$0.00`.

6. **Fallback strategy (No read-only competition fallback)**
   - **Priority A:** Squads Review + Approve + Reject + Execute.
   - **Priority B:** Squads Review + Approve + Reject.
   - **Priority C:** Mobile token inspection + review and signing of a supported Devnet transfer through MWA.
   - A read-only application is not an acceptable final competition fallback.

## Integration Ownership (`docs/OWNERSHIP.md`)

- **Agent 1 (Kotlin Wire + Token-2022):** `solana/wire/`, `solana/token2022/`, ALT resolution, binary JUnit tests.
- **Agent 2 (Kotlin Squads + Review):** `solana/squads/`, `solana/review/`, `ProposalReviewState`, `NormalizedReviewModel` contract.
- **Agent 3 (CoinGecko Worker):** `worker/market/`, `MarketDataProvider` contract, cache, attribution, API tests.
- **Agent 4 (Squads Devnet Backend):** `worker/demo/`, `worker/proposal/`, per-session vault provisioning & funding (prioritized before optional identity features).
- **Agent 5 (Android Integration Lead):** `MainActivity`, navigation, ViewModels, `build.gradle.kts`, `AndroidManifest.xml`, MWA / Seeker Connect, shared Android configuration.
- **Agent 6 (Compose UI):** `SunlitTheme` (`#F5F7FB` canvas, `#FFFFFF` surface, `#111827` primary text, `#64748B` secondary, `#2457E6` action, `#087F5B` positive, `#A16207` warning, `#C62828` critical, `#E2E8F0` border; minimal blur/glass), 4 screens, CameraX QR.
- **Agent 7 (Desktop + QA + Release):** Desktop QR companion, cross-language `test-vectors/` fixture generator (`manifest.json` + SHA-256 + `.bin` + `.expected.json`), CI, README, universal vs ABI APK packaging, release verification.

## Environment Independence & Capability Gates (`G0 → G7`)

- **Wave -1 (Environment Capability Discovery)** đã được xác minh trên VPS (`/srv/workspace/gatolana`, JDK 17, Android SDK 35/36/37, Gradle cache dùng chung, Node v22.14.0, SSH deploy key riêng, Cloudflare env hook riêng); các bước phụ thuộc UI Emulator/Seeker thật (G1/G4/G7 media) chạy trên Windows PC / Seeker dùng APK build từ VPS hoặc CI.
- Replace fixed-duration waves with capability-based integration gates:
  - **G0:** Official `kotlin-compose-minimal` template builds cleanly.
  - **G1:** `FakeWallet` connects and signs a real transaction via MWA.
  - **G2:** Backend creates a real Devnet Squads v4 multisig + active proposals.
  - **G3:** Kotlin independently reads & decodes the proposal accurately.
  - **G4:** A brand-new `FakeWallet` signs a real Squads `Reject` (and `Approve`) vote confirmed on Solana Devnet Explorer.
  - **G5:** CoinGecko Market Review & 4-screen Compose UI work end-to-end.
  - **G6:** Desktop QR Companion & Mobile Gate (`ACTION_SEND` / `ACTION_PROCESS_TEXT`) work end-to-end.
  - **G7:** Signed release APK passes clean-install QA & `0 leaked keys` scan.
- Use measured results only. Never fabricate builds, signatures, deployments, coverage, screenshots, or on-chain confirmations.
