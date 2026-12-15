# Kế Hoạch Cập Nhật **Gatolana V2** (Bản VPS `/srv/workspace/gatolana`)

> **Bối cảnh kiểm chứng:** Dựa trên mã nguồn V1 thực tế của `HEVANlamo/gatolana` (`/srv/workspace/gatolana`, commit `44fc89b`) và worker live `https://gatolana-worker.hiehie3829.workers.dev` (`marketDataTier: "pro"`, `demoProposerConfigured: true`, `assetlinks.json` 200 OK).

---

## 0. Đường Dẫn & Hạ Tầng Thực Thi Trên VPS (`192.168.2.5`)

| Thành phần | Đường dẫn / Giá trị thật trên VPS | Lưu ý cho mọi agent |
|---|---|---|
| **Repo Git** | `/srv/workspace/gatolana` (`origin/main` → `git@github.com:HEVANlamo/gatolana.git`) | Quyền `vpsadmin:agypool` (`setgid 2775` + ACL `g:agypool:rwX`) |
| **Android Toolchain** | `JAVA_HOME=/opt/android-tools/jdk-17`, `ANDROID_HOME=/opt/android-tools/android-sdk`, `GRADLE_USER_HOME=/opt/gradle-home` | `apksigner` nằm tại `/opt/android-tools/android-sdk/build-tools/35.0.0/apksigner` |
| **Cloudflare Env** | `/opt/agy-pool/keys/gatolana-cf.env` (ngoài Git) | Tự nạp bởi `pool_server.py` khi `cwd` nằm trong `/srv/workspace/gatolana` |
| **CoinGecko Pro Env** | `/opt/agy-pool/keys/gatolana-coingecko.env` (ngoài Git) | Tuyệt đối không ghi vào Git/APK; dùng `npx wrangler secret put` khi cần |
| **Demo Proposer Env** | `/opt/agy-pool/keys/gatolana-demo-proposer.env` (ngoài Git) | Chứa keypair Devnet proposer đã cấu hình |
| **Release Keystore & Env** | `/opt/agy-pool/keys/gatolana-release.jks` & `/opt/agy-pool/keys/gatolana-release.env` (ngoài Git) | Khớp chứng chỉ `4E:D3:A1:9F:...` đang phục vụ ở `/.well-known/assetlinks.json` |
| **Thư mục xuất APK & Report** | `/srv/workspace/reports/gatolana/` | Copy toàn bộ Release APKs V2 + `SHA256SUMS.txt` + `V2_SUMMARY.md` ra đây để tải về máy Windows QA |
| **Phạm vi VPS vs Thiết bị thật** | **VPS tự chạy & đo thật:** Unit test Kotlin/Worker, `wrangler deploy`, kiểm chứng sống **Gate U0 (tạo Demo Vault 3/3 liên tiếp)**, `verify-ui-no-ai-copy.mjs`, ký Release APK + `apksigner` SHA-256 + `verify-apk-no-secrets.mjs`.<br>**Windows PC / Android thật (`U1`, `U3`, `U4`, `U5` cuối):** Cài APK từ `/srv/workspace/reports/gatolana/` lên máy có Telegram/X/Discord/Chrome/Phantom/Solflare/FakeWallet để bấm link ngoài, test switching ví, chụp ảnh & quay video ≤ 3 phút. | Tuyệt đối không tự bịa kết quả bấm UI trên thiết bị ngoài |

---

## 1. Thống Nhất Định Vị Sản Phẩm & Ngôn Ngữ Thiết Kế

- **Định vị cốt lõi:** **Gatolana** là **lớp kiểm định token và giao dịch Solana độc lập với nhà cung cấp ví** (hỗ trợ Phantom, Solflare, Backpack, Seeker Seed Vault, FakeWallet và mọi ví MWA tương thích).
- **Trải nghiệm trung tâm hằng ngày (Primary):** **Mobile Gate** — cảnh báo chủ động bằng bottom sheet ngay khi người dùng **bấm link token** (`pump.fun`, `dexscreener.com`, `solscan.io`, `birdeye.so`, `jup.ag`, `geckoterminal.com` khi Android định tuyến sang app), **quét mã QR**, **bôi đen địa chỉ** (`ACTION_PROCESS_TEXT`), **chia sẻ** (`ACTION_SEND`), hoặc **chuẩn bị ký giao dịch** trong mọi luồng Gatolana tiếp nhận (`solana:` URI, giao dịch thông thường, raw tx review) — **không bắt buộc dùng Squads hay kết nối ví trước**.
- **Chế độ mở rộng (Optional / Secondary):** **Squads v4 2-of-2 Co-Signer** — giữ nguyên giá trị đồng ký độc lập từ máy tính và Per-Session Devnet Demo Vault cho giám khảo, nhưng không còn là rào cản bắt buộc cho người dùng ví thông thường.
- **Định hướng thiết kế UI:** Tối giản như ứng dụng ngân hàng hoặc ví điện tử chuyên nghiệp — ưu tiên dữ liệu, hành động và trạng thái; không câu slogan, không tự khen, không mô tả thừa trên các màn hình chức năng.
- **Nguyên tắc trung thực kỹ thuật:** Công bố rõ giới hạn của Android/MWA — Gatolana hỗ trợ đa ví MWA và tự động cảnh báo trước khi ký trong mọi luồng Gatolana tiếp nhận; không tuyên bố có thể tự chặn mọi phiên ký trực tiếp giữa dApp bên ngoài và ví khác khi chưa có tích hợp tương ứng.

---

## 2. Đặc Tả Chi Tiết 6 Hạng Mục P0 (Theo Đúng File Thực Tế Trong `/srv/workspace/gatolana`)

### P0-1. Sửa Lỗi RPC `429 Too Many Requests` Khi Tạo Demo Vault
- **Nguyên nhân gốc đã xác định:**
  - `worker/wrangler.toml` đang trỏ cứng vào `SOLANA_DEVNET_RPC_URL = "https://solana-devnet.api.onfinality.io/public"` (endpoint public của OnFinality có rate-limit rất thấp).
  - `worker/src/routes/demo.ts` chỉ khởi tạo **1 `Connection(rpcUrl, 'confirmed')` duy nhất**, không có danh sách RPC dự phòng và không có retry/failover khi gặp HTTP `429` trong bước `SESSION_CREATED → MULTISIG_CREATED`.
- **Giải pháp triển khai:**
  1. **Thay thế OnFinality & thêm RPC Fallback Pool:**
     - Cập nhật `worker/wrangler.toml`: dùng `SOLANA_DEVNET_RPC_URL = "https://api.devnet.solana.com"` làm primary mặc định (hoặc secret riêng nếu cấu hình) + `SOLANA_DEVNET_RPC_FALLBACK_URLS` gồm `https://devnet.rpcpool.com`, `https://rpc.ankr.com/solana_devnet`, `https://api.devnet.solana.com`. **Tuyệt đối loại bỏ `solana-devnet.api.onfinality.io/public`.**
  2. **Thêm `ResilientSolanaRpcPool` trong `worker/src/services/rpcPool.ts`:**
     - Bounded retry: tối đa **2 lần thử lại có backoff + jitter** (`350ms`, `900ms`) trên RPC hiện tại khi gặp `429` / `502` / `503` / timeout, sau đó **tự động chuyển sang RPC kế tiếp trong pool** (tổng thời gian chặn trần rõ ràng).
     - Ghi nhận endpoint RPC đang dùng trong log/diagnostics (ẩn mọi API key).
  3. **Khôi phục phiên idempotent trong `worker/src/routes/demo.ts`:**
     - Lưu checkpoint sau **mỗi bước** của state machine (`MULTISIG_CREATED`, `VAULT_FUNDED`, `DEMO_ASSETS_READY`, `PROPOSALS_CREATED`, `PROPOSALS_ACTIVATED`, `FIRST_VOTES_CONFIRMED`) vào `GATOLANA_KV`.
     - Khi client bấm **Retry / Resume Session** sau lỗi tạm thời, tiếp tục từ `lastCompletedStage` thay vì tạo lại multisig hoặc chi tiêu SOL lặp lại.
     - Tái sử dụng 1 Token-2022 Devnet trap mint đã tạo sẵn (cấu hình/lưu trong `GATOLANA_KV`) để giảm mạnh số lượng RPC write calls cho mỗi phiên demo.
- **Nghiệm thu (Gate U0 trên Worker live):** Chạy thành công tạo phiên mới liên tiếp **3/3 lần** với 3 địa chỉ ví khác nhau, tạo đủ cả **Proposal A (rủi ro)** và **Proposal B (hợp lệ)** ở trạng thái sẵn sàng bỏ phiếu (`READY_FOR_JUDGE`).

---

### P0-2. Automatic Link Review Popup (6 Domain: Pump.fun, DexScreener, Solscan, Birdeye, Jupiter, GeckoTerminal)
- **Nguyên nhân gốc đã xác định:**
  - `app/src/main/AndroidManifest.xml` hiện chỉ khai báo intent-filter cho `ACTION_PROCESS_TEXT`, `ACTION_SEND`, `gatolana://`, `solana:` — **chưa có intent-filter `ACTION_VIEW` `https://` cho 6 nền tảng token**.
  - `app/src/main/java/app/gatolana/mobile/GateActivity.kt` chưa có đủ **`Cancel`** và **`Continue to website`**, chưa bảo toàn `originalUrl` để mở tiếp sang trình duyệt ngoài mà không lặp lại.
- **Giải pháp triển khai:**
  1. **Android `ACTION_VIEW` trên `GateActivity` cho đúng 6 domain (có pathPrefix cụ thể, 0 AccessibilityService, 0 background monitoring):**
     - `pump.fun` / `www.pump.fun` (`/coin/`)
     - `dexscreener.com` (`/solana/`)
     - `solscan.io` (`/token/`)
     - `birdeye.so` / `www.birdeye.so` (`/token/`)
     - `jup.ag` / `www.jup.ag` (`/swap/`, `/tokens/`)
     - `geckoterminal.com` / `www.geckoterminal.com` (`/solana/pools/`, `/solana/tokens/`)
     - **Tuyệt đối không** tự popup khi chỉ thấy địa chỉ token trên màn hình; giữ `ACTION_SEND` và `ACTION_PROCESS_TEXT` làm luồng fallback độc lập.
  2. **Domain-specific URL parsing & Mint Resolution (`data/GateIntentParser.kt` + Worker `/v1/market/resolve-pool`):**
     - Trích xuất trực tiếp `mint` từ Pump.fun, Solscan, Birdeye, Jupiter, GeckoTerminal `/tokens/`.
     - Với URL dạng pool (`dexscreener.com/solana/<pair>` và `geckoterminal.com/solana/pools/<pool>`): Worker tra cứu chính xác base token mint qua GeckoTerminal/CoinGecko API rồi trả thẳng dữ liệu token/review.
     - Bảo toàn nguyên vẹn `originalUrl` (kể cả query params).
  3. **Bottom sheet mở rộng ngay lập tức, 0 cần ví / 0 cần Squads, 0 cần cuộn:**
     - Hiển thị ngay skeleton loading → điền gọn các chỉ số cốt lõi (Symbol, `MAINNET` 1 dòng ngang, giá, Liquidity, 24h volume, Top 10 holders, Mint/Freeze authority, Transfer fee, `Data by CoinGecko ↗`) trong vùng nhìn đầu tiên.
  4. **Hành động `Cancel` và `Continue to website` (chống mở lặp vô hạn):**
     - **`Cancel`:** Gọi `finish()`, quay lại chính xác app trước đó (Telegram / X / Discord / Chrome).
     - **`Continue to website`:** Mở `originalUrl` bằng trình duyệt thật (dùng `PackageManager.queryIntentActivities` với `https://example.com` và lọc bỏ `packageName == "app.gatolana.mobile"` để chọn browser mặc định/chooser, **không bao giờ mở ngược lại `GateActivity`**).
  5. **Màn hình thiết lập mở link mặc định gọn sạch:**
     - Thẻ **`Link review`** kiểm tra trạng thái thực tế qua Android `DomainVerificationManager` (API 31+), có nút **`Open Android link settings`** mở thẳng `Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` cùng hướng dẫn 2 dòng ngắn chọn 6 domain hỗ trợ. *(Dùng nhãn tự nhiên như `Open token links` / `Link review`, tránh từ cấm `protection`).*
  6. **Công bố trung thực giới hạn định tuyến Android:** Nêu rõ trong `README.md` rằng `DomainVerificationManager` yêu cầu người dùng bật tay với domain bên thứ 3 và Custom Tabs trong một số app có thể mở trình duyệt nội bộ nếu chưa chọn mở bằng app ngoài.

---

### P0-3. Hỗ Trợ Đa Ví (Universal Wallet Support) & Pre-Sign Review Ngoài Squads
- **Nguyên nhân gốc đã xác định:** `wallet/SeekerWalletManager.kt` chưa có cơ chế phát hiện/chuyển đổi nhiều ví MWA và luồng ký còn nặng về Squads vote.
- **Giải pháp triển khai:**
  1. **Kiến trúc ví độc lập — 0 hardcode Phantom (`wallet/WalletRegistry.kt` + `wallet/SeekerWalletManager.kt`):**
     - Truy vấn `PackageManager` cho scheme `solana-wallet://` để nhận diện các ví MWA đã cài trên máy (Phantom, Solflare, Backpack, Seeker Seed Vault, FakeWallet, hoặc ví MWA khác).
     - Lưu thông tin ví đang kết nối (`walletName`, `walletUriBase`, `activeCluster`, `capabilities`: hỗ trợ Legacy/v0, `signAndSendTransactions` hay fallback `signTransactions` + broadcast qua `SolanaRpcClient`).
     - Thêm **`Switch wallet`**: xóa cache authorization hiện tại và mở lại MWA chooser để chuyển tự do giữa các ví.
  2. **Dùng chung bộ kiểm định giao dịch (`NormalizedReviewModel`) cho MỌI luồng ký ngoài Squads:**
     - `Input (solana: Pay / Transfer / gatolana://review-tx / Squads Proposal)` → **Gatolana Review** (Tài sản gửi/nhận, USD CoinGecko, Existing Permissions vs Permission Changes, Rủi ro) → **`Cancel`** hoặc **`Continue to wallet`** → **Ký trên ví MWA đã chọn** → **Confirmation & Explorer**.
     - Mở rộng `GateActivity.kt` & `TransactionReviewScreen.kt` để kiểm định và ký trực tiếp: `solana:` payment/transfer, direct SOL/SPL transfer (Devnet & Mainnet, không cần Squads), và raw unsigned tx (`gatolana://review-tx?tx=<base64>&cluster=...`) qua `LegacyMessageDecoder` / `VersionedMessageDecoder` + `IndependentVerificationGate`.
  3. **Bảng công bố trung thực trong `README.md`:** Ghi rõ ví nào chỉ mới kiểm chứng compile MWA vs đã test thực trên thiết bị; nêu rõ Gatolana cảnh báo trước khi ký trên mọi luồng đi qua Gatolana, không chặn trực tiếp các phiên ký ngoài giữa dApp khác và ví khi chưa tích hợp.

---

### P0-4. Giảm Sự Phụ Thuộc Vào Squads — Đưa Mobile Gate Về Trung Tâm
- Sắp xếp lại `ui/screens/HomeScanScreen.kt`:
  1. **Khối 1 — Connected Wallet & Switcher (Đầu màn hình):** Hiển thị ví đang kết nối + nút `Connect` / `Switch wallet`, không bắt buộc tạo Vault.
  2. **Khối 2 — Mobile Gate (Trung tâm hằng ngày):** Trạng thái Link review (`Pump.fun · DexScreener · Solscan · Birdeye · Jupiter · GeckoTerminal`) + nút mở link settings, ô nhập link/mint/`solana:` + nút **`Scan QR`**, và nút **`Review transaction`** (gửi/duyệt giao dịch thường không cần Squads).
  3. **Khối 3 — Squads v4 Co-Signer (Mục phụ thu gọn ở dưới):** Giữ nguyên **`Start Devnet Demo Session`** + quét QR Proposal cho giám khảo & người dùng Co-Signer.

---

### P0-5. Hiển Thị Kết Quả Ngay Lập Tức Sau Khi Quét QR (Không Cần Cuộn)
- Trong `HomeScanScreen.kt`, `MainViewModel.kt`, `ui/components/QrScannerView.kt`, `ui/components/TokenResultSheet.kt`:
  1. Đóng CameraX preview ngay frame đầu tiên giải mã được QR (tránh quét lặp).
  2. Với Token mint / URL / địa chỉ: **tự bật ngay `ModalBottomSheet` mở rộng sẵn (`skipPartiallyExpanded = true`)** kèm **skeleton loading**, hiển thị đủ dữ liệu cốt lõi **không cần cuộn**: Symbol + `MAINNET` (1 dòng), địa chỉ + nút copy, giá + %24h, Liquidity, 24h volume, Top 10 holders, Mint/Freeze/Transfer fee, `Technical details ›`, `Data by CoinGecko ↗`, và nút **`Scan again`**.
  3. Với Squads Proposal QR / `solana:` payment/tx request: chuyển thẳng sang màn **`TransactionReviewScreen`**.

---

### P0-6. Tối Giản Giao Diện, Loại Bỏ Hoàn Toàn Văn Phong AI
- Áp dụng trên toàn bộ `app/src/main/` (`HomeScanScreen`, `GateActivity`, `TransactionReviewScreen`, `TechnicalDetailsScreen`, `ConfirmationHistoryScreen`, `ReviewCards`, `strings.xml`):
  - **Từ CẤM tuyệt đối (kiểm tra bằng `scripts/verify-ui-no-ai-copy.mjs` ra `0 matches`):**
    `Smart`, `Powerful`, `Advanced`, `Seamless`, `Instant`, `Protection`, `Companion`, `Journey`, `Confidence`, `Comprehensive`, `Intelligence` (case-insensitive trong UI user-facing strings).
  - Bỏ tagline/mô tả dài ở màn hình chức năng (chỉ giữ tagline trong README/video).
  - Thay bằng ngôn ngữ ngắn kiểu banking/wallet: `Scan QR`, `Review transaction`, `Token details`, `Market data`, `Connect wallet`, `Get started`, `Risks`, `Signing key`, `Connected`. Chuyển các phần giải thích dài vào `ⓘ` hoặc `Technical details`.

---

## 3. Đặc Tả Chi Tiết 4 Hạng Mục P1

- **P1-5 (`MAINNET`/`DEVNET` 1 dòng ngang):**
  - `GateActivity.kt`: thêm `Modifier.weight(1f)` cho cột tiêu đề bên trái để không ép `ClusterTag`; `ClusterTag` và mọi `NetworkBadge` trong `ReviewCards.kt` bắt buộc dùng `maxLines = 1`, `softWrap = false`, `overflow = TextOverflow.Clip`.
- **P1-6 (Hoàn thiện Popup `GateActivity` độc lập):**
  - `AndroidManifest.xml`: bỏ `android:taskAffinity=""`, dùng `launchMode="standard"` (hoặc `singleTop`) với `Theme.Gatolana.GateSheet` và `excludeFromRecents="true"` để `finish()` trả về đúng app cũ (Telegram/X/Chrome), không văng về Home.
  - Tách nhãn & `GateInvocationSource` riêng cho `LINK_CLICK`, `ACTION_PROCESS_TEXT`, `ACTION_SEND`, `SOLANA_URI`, `DEEP_LINK`; hỗ trợ ký trực tiếp `SOLANA_URI` từ `GateActivity` (`Cancel` / `Continue to wallet`).
- **P1-7 (`Hardware Origin` trung tính):**
  - `HomeScanScreen.kt`: đổi sang **`"Not verifiable via RPC"`** với màu xám trung tính **`SunlitPalette.TextSecondary` (`#64748B`)**, không dùng màu cảnh báo `Warning`.
- **P1-8 (Xác minh Phantom / Digital Asset Links):**
  - `SeekerWalletManager.kt`: sửa `icon = "favicon.png"` → **`icon = "/favicon.png"`**, `uri = "https://gatolana-worker.hiehie3829.workers.dev"`.
  - `AndroidManifest.xml`: thêm `<intent-filter android:autoVerify="true">` cho `https://gatolana-worker.hiehie3829.workers.dev` (`/proposal`, `/token`, `/review`).
  - Đối chiếu `/opt/android-tools/android-sdk/build-tools/35.0.0/apksigner verify --print-certs` trên Release APK V2 khớp 100% với `https://gatolana-worker.hiehie3829.workers.dev/.well-known/assetlinks.json`.

---

## 4. Phân Công Song Song 7 AI Agents & Cổng Kiểm Chứng (`U0 → U5`)

| Agent | Module sở hữu (không trùng lặp) | Đầu ra V2 |
|---|---|---|
| **Agent 1 (Worker RPC Pool & Demo Vault)** | `worker/wrangler.toml`, `worker/src/services/rpcPool.ts`, `worker/src/routes/demo.ts`, `worker/test/demoVault.test.ts` | **P0-1** |
| **Agent 2 (Worker Market, Links & Well-Known)** | `worker/src/routes/market.ts`, `worker/src/routes/wellKnown.ts`, `worker/src/services/marketDataProvider.ts`, `worker/test/marketDataProvider.test.ts` | **P0-2 (resolve-pool) + P1-8** |
| **Agent 3 (Manifest, Intent Parser & GateActivity)** | `app/src/main/AndroidManifest.xml`, `app/.../data/GateIntentParser.kt`, `GateActivity.kt`, `res/values/themes.xml` | **P0-2 + P0-6 + P1-5 + P1-6** |
| **Agent 4 (Universal Wallet Layer)** | `app/.../wallet/WalletRegistry.kt`, `SeekerWalletManager.kt`, `IndependentVerificationGate.kt` | **P0-3 + P1-8** |
| **Agent 5 (Integration Lead & ViewModel)** | `MainActivity.kt`, `MainViewModel.kt`, `data/AppViewModel.kt`, `data/Models.kt`, `data/ProxyApiClient.kt` | **P0-3 + P0-4 + P0-5** |
| **Agent 6 (Compose UI, QR Sheet & Hardware Origin)** | `ui/screens/*.kt`, `ui/components/ReviewCards.kt`, `QrScannerView.kt`, `TokenResultSheet.kt`, `res/values/strings.xml` | **P0-4 + P0-5 + P0-6 + P1-5 + P1-7** |
| **Agent 7 (QA Scripts, Compatibility & Docs)** | `scripts/verify-ui-no-ai-copy.mjs`, `README.md`, `dapp-store/config.yaml`, `.github/workflows/ci.yml` | **P0-3 + P0-6 + P1-8** |

**Cổng nghiệm thu:**
- **Tự động xác thực xong ngay trên VPS ở V2 Wave 2:** `U0` (gọi live `/v1/demo/session` **3/3 lần liên tiếp** với 3 ví khác nhau, 0 lỗi 429, đủ Proposal A & B), `U2` audit code (0 từ cấm UI copy + unit test), `U5` build & ký Release APK V2 + `apksigner` khớp `assetlinks.json` + `0 secrets`.
- **QA tương tác trên thiết bị thật / Windows sau khi VPS xong:** `U1` (bấm link thật từ Telegram/X/Discord/Chrome), `U3` (switch Phantom/Solflare/FakeWallet & ký tx thường), `U4` (Squads Co-Signer trên FakeWallet), `U5` (cài Release APK lên máy có Phantom, chụp 4 screenshots & quay video ≤ 3 phút).
