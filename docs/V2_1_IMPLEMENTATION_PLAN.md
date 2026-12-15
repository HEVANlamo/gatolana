# Master Implementation Plan v2.1 — **Gatolana** (Bản VPS `/srv/workspace/gatolana`)

> [!IMPORTANT]
> **Định vị chốt mục tiêu Top 1 (4 Trụ cột + CoinGecko ở trung tâm quyết định ký):**
> 1. **Link Review** — Kiểm tra domain & token trước khi mở website (chạy cục bộ trước, không spam web thường).
> 2. **Signature Review** — Giải thích nội dung `signMessage` / SIWS, chống blind signing & lệch domain.
> 3. **Transaction Impact** — **Định lượng thiệt hại & số dư chịu rủi ro bằng USD (CoinGecko)** + **Phát hiện token giả mạo (Fake Token Detection)** ngay tại thời điểm chuẩn bị ký.
> 4. **Wallet Exposure** — **Quét toàn bộ quyền tài sản đã cấp (active delegates & Token-2022 permissions)** và định giá tổng số dư đang chịu rủi ro bằng CoinGecko ngay sau khi kết nối ví.
>
> **Squads v4 Co-Signer** giữ ở mục tùy chọn nâng cao (không xóa). **Không dùng `AccessibilityService`. Không viết copy marketing. Giữ nguyên toàn bộ cải tiến contrast / giao diện / QA ở commit `049acf2` và WindowInsets ở `3c1ab8f`. Chỉ triển khai mở rộng sau khi Cổng 1 (Vertical Slice Browser → MWA Devnet) build & test pass.**

---

## 1. Môi Trường Thực Thi Thực Tế Trên VPS `192.168.2.5`

| Thành phần | Trạng thái xác minh trên VPS | Chi tiết vận hành |
|---|---|---|
| **Repository Git** | Đã đồng bộ từ `origin/main` (`049acf2`) | `/srv/workspace/gatolana` (`vpsadmin:agypool`, `setgid 2775` + ACL `g:agypool:rwX`) |
| **JDK 17** | Đã có sẵn | `/opt/android-tools/jdk-17` (`JAVA_HOME` tự nạp) |
| **Android SDK** | Đã có sẵn | `/opt/android-tools/android-sdk` (`android-35/36/37`, `build-tools/35.0.0`, `apksigner`) |
| **Gradle Cache dùng chung** | Đã có sẵn | `/opt/gradle-home` (`GRADLE_USER_HOME`) |
| **Node / npm** | Đã có sẵn | `node v22.14.0`, `npm 10.9.2` |
| **Cloudflare Wrangler** | **ĐÃ xác thực sẵn** | `/opt/agy-pool/keys/gatolana-cf.env` tự nạp bởi `pool_server.py` → deploy trực tiếp Worker mới (`/v1/guard/*`) lên `https://gatolana-worker.hiehie3829.workers.dev` |
| **Release Keystore & Secrets** | **ĐÃ có sẵn ngoài Git** | `/opt/agy-pool/keys/gatolana-release.jks` & `/opt/agy-pool/keys/gatolana-release.env` (`SHA-256 4E:D3:A1:9F:...`), `/opt/agy-pool/keys/gatolana-coingecko.env`, `/opt/agy-pool/keys/gatolana-helius.env` |
| **MWA SDK & RPC/Proxy** | Đã có trong repo | `seeker-connect-core:0.2.0`, `SolanaRpcClient.kt` (`simulateTransaction`), `ProxyApiClient.kt` (`gatolana-worker.hiehie3829.workers.dev`, giá thiếu không bao giờ ép `\$0.00`) |
| **UI Copy & Secret Audit** | Đã có trong `scripts/` | `scripts/verify-ui-no-ai-copy.mjs` (`0` từ cấm trong UI strings & `strings.xml`) và `scripts/verify-apk-no-secrets.mjs` |
| **Output APKs & Report** | Xuất ra thư mục báo cáo | `/srv/workspace/reports/gatolana/` (`app-x86_64-debug.apk`, `app-arm64-v8a-debug.apk`, `app-universal-debug.apk` + Signed Release APKs + `SHA256SUMS.txt` + `V2_1_SUMMARY.md`) |
| **Ranh giới VPS vs Máy Windows (`emulator-5554`)** | **VPS:** Compile Kotlin/Compose, chạy JUnit + Vitest, deploy live Worker `/v1/guard/*`, build & ký Debug + Release APKs, audit `apksigner`, `0 secrets`, `0 AI copy`.<br>**Windows PC (`emulator-5554` / Seeker):** Cài APK build từ VPS để bấm QA tương tác thật với `FakeWallet` / WebView `demo_dapp.html` / dApp thật (`jup.ag`, `pump.fun`, `raydium.io`) và chụp ảnh/video cuối. | Tuyệt đối không bịa kết quả chạy GUI/emulator ngoài VPS |

---

## 2. Nguyên tắc bắt buộc (P0.1 – P0.5, Quyền riêng tư & Scope Lock)

### P0.1 — Không cam kết nhận 100% link
- Android không có vai trò "Default Web3 Browser"; Telegram/X mở Custom Tabs và Android Verified App Links mở thẳng app đích.
- Phân loại 5 nhóm URL rõ ràng để **không bật popup làm phiền** trên YouTube, Facebook hay trang tin tức:

| Loại URL | Trạng thái | Hành vi |
|---|---|---|
| Website thông thường | `NORMAL` | Mở bình thường trong WebView (không popup) |
| Website Web3 đã biết (`jup.ag`, `pump.fun`, `raydium.io`...) | `KNOWN DOMAIN` | Mở bình thường; chỉ bật Review Sheet khi web gọi `connect` / `sign*` |
| Link token trên sàn / explorer | `TOKEN LINK` | Hiện **Token Market Review** (CoinGecko + Token-2022 + Fake Token check) |
| Website Earn / Airdrop lạ hoặc giả mạo tên miền | `SUSPICIOUS` | Hiện sheet **Suspicious website** kèm lý do cụ thể |
| Website phishing đã xác định | `BLOCKLISTED` | Cảnh báo nghiêm trọng, nút chính **Go back** |

### P0.2 — Ranh giới tin cậy WebView ↔ Native Bridge
- `@JavascriptInterface` chỉ mở **duy nhất 1 hàm** `postMessage(requestJson)` với whitelist: `connect`, `disconnect`, `signMessage`, `signIn`, `signTransaction`, `signAllTransactions`, `signAndSendTransaction`.
- **Origin thật lấy duy nhất từ `webView.url` trên Android main thread** — không tin origin từ JS.
- JS không có quyền truy cập RPC, ví MWA, `HistoryStore` hay cài đặt. Tắt `allowFileAccess`, `allowContentAccess`, `allowFileAccessFromFileURLs`, `allowUniversalAccessFromFileURLs`, tắt mixed content.
- **Tương thích dApp thật** (`jup.ag`, `pump.fun`, `raydium.io`) được kiểm thử tách biệt trên thiết bị thật/emulator và công bố trung thực trong **Compatibility Matrix** (không tuyên bố chặn ví phổ quát).

### P0.3 — Kiến trúc Native-First (Tuân thủ thể lệ Seeker Track)
- **100% Native Kotlin + Jetpack Compose:** Home, Browser chrome, Domain Analysis, Message/SIWS Analysis, Wire/ALT/Token-2022/Squads Decoders, Economic Impact Engine, Fake Token Detector, Wallet Exposure Scanner, CoinGecko integration, MWA 2.0, History, Settings.
- **WebView:** Chỉ dùng để hiển thị nội dung trang web bên thứ ba.

### P0.4 — Demo rủi ro chỉ đọc (Non-Executable) + 1 Giao dịch Devnet vô hại ký thật
Mọi tình huống rủi ro đều gắn `simulationOnly = true` ở tầng controller — **khóa cứng, không bao giờ chuyển sang `SeekerWalletManager` / MWA**:

| # | Kịch bản Demo | Phương thức | Có gọi MWA ký? |
|---|---|---|---|
| 1 | **Phishing domain** | Domain kiểm soát (`jupiter-rewards.example`) | Không (chỉ đọc) |
| 2 | **Suspicious connection** | Trang demo nội bộ giả lập `connect()` từ domain đáng ngờ | Không (chỉ đọc) |
| 3 | **Blind signature** | Payload binary/hex mẫu + SIWS lệch domain chỉ để phân tích | Không (chỉ đọc) |
| 4 | **Unlimited approval (Hero Demo)** | Fixture SPL `Approve` USDC (`u64::MAX`) giải mã thật bằng `LegacyMessageDecoder` + `PermissionAnalyzer` + định giá CoinGecko (`\$4,820.00 Balance exposed`) | Không (chặn cứng) |
| 5 | **Fake token / Address poisoning** | Fixture token giả tên `USDC` lệch mint (`7xK9...mP28` vs `EPjF...Dt1v`) & địa chỉ giả trùng 4 ký tự đầu/đuôi | Không (chỉ đọc) |
| 6 | **Token-2022 risky permissions** | Tài khoản mẫu (`PYUSD` / Devnet fixture) có `Permanent Delegate` & `Freeze Authority` | Không (chỉ đọc) |
| 7 | **Valid Devnet transaction** | Trang demo nội bộ (`https://appassets.androidplatform.net/assets/demo_dapp.html`) ký giao dịch Devnet vô hại (`0.0001 SOL` tự chuyển cho chính ví) | **Có** (ký & xác nhận thật qua MWA 2.0) |

### P0.5 — Nhãn trung thực & Quyền riêng tư
- Dùng đúng 4 nhãn domain: **`KNOWN DOMAIN`** · **`UNKNOWN`** · **`SUSPICIOUS`** · **`BLOCKLISTED`** *(không đánh đồng `KNOWN DOMAIN` = an toàn)*.
- Mỗi cảnh báo nêu lý do cụ thể (ví mới ≠ lừa đảo; từ khóa `airdrop` ≠ phishing; punycode ≠ độc hại; `Permanent Delegate` có sẵn trên mint ≠ giao dịch hiện tại đang cấp quyền mới).
- **Privacy-first:** Ưu tiên kiểm tra 100% cục bộ; **không bao giờ** gửi full URL (path/query/token đăng nhập) lên Worker — chỉ gửi `hostname` khi cần thiết; có nút **Clear history** và công tắc tắt **Save browsing history**.

### Scope Lock — Những gì TUYỆT ĐỐI KHÔNG bổ sung
- Không EVM / Rabby / MetaMask · Không `AccessibilityService` · Không AI chatbot · Không ML dự báo giá · Không biểu đồ phức tạp · Không Auto-Sell.

---

## 3. Thiết kế kỹ thuật cho 3 tính năng tạo đột phá (CoinGecko làm lõi quyết định)

### ⭐ 3.1 Transaction Economic Impact (Ưu tiên số 1 sau Cổng 1)
- **Module mới:** `app/src/main/java/app/gatolana/mobile/security/TransactionEconomicImpactAnalyzer.kt`
- **Đầu vào:** `AssetChangeAnalyzer` + `SolanaRpcClient.simulateTransaction` (khi có), `PermissionAnalyzer`, số dư hiện tại của ví (`getTokenAccountsByOwner` / `getBalance`), và giá/thanh khoản/volume từ **CoinGecko** qua `ProxyApiClient` (`/v1/market/*`).
- **Phân biệt rõ 3 đại lượng:** `Estimated value change`, `Balance exposed` (với `Approve`/`Unlimited` = `min(allowance, balance) × priceUsd`; với `SetAuthority` = toàn bộ số dư account), và `Confirmed outcome` (chỉ ở Confirmation/History). Thiếu giá CoinGecko → `Price unavailable` (tuyệt đối không `\$0.00`).
- **Tác động thanh khoản:** Tính tỷ lệ `sendUsd / poolLiquidityUsd` để cảnh báo `Low pool liquidity` / `High price impact`.

### ⭐ 3.2 Fake Token Detection — Token Identity Mismatch (Ưu tiên số 2)
- **Module mới:** `app/src/main/java/app/gatolana/mobile/security/FakeTokenDetector.kt`
- Dùng chung tại 3 nơi: QR Scan, Link Review, và Transaction Review.
- **Canonical Mint Registry offline** (chạy 0ms) cho `USDC`, `USDT`, `SOL`/`wSOL`, `JUP`, `BONK`, `WIF`, `PYUSD`, `SKR`, `JLP`, `mSOL`, `jitoSOL`, `RAY`, `ORCA`, `POPCAT`, `FARTCOIN`, `TRUMP`, `PENGU`, `WBTC`, `WETH`, chuẩn hóa zero-width/homoglyph Cyrillic-Latin.
- Nếu `symbol`/`name` trùng/giả dạng nhưng `mint != expectedMint` → gắn cờ **`Token identity mismatch`** kèm `Expected mint` vs `Received mint` + Liquidity / Pool age từ CoinGecko.

### ⭐ 3.3 Wallet Exposure — Kiểm tra quyền tài sản đã cấp (Ưu tiên số 3)
- **Mở rộng `app/src/main/java/app/gatolana/mobile/data/SolanaRpcClient.kt`:** thêm `getTokenAccountsByOwner(cluster, owner, programId)` cho cả SPL Token (`Tokenkeg...`) và Token-2022 (`TokenzQd...`) dạng `base64`.
- **Module mới:** `app/src/main/java/app/gatolana/mobile/security/WalletExposureScanner.kt` (decode layout 165B SPL Token Account + kiểm tra `Permanent Delegate` qua `Token2022Inspector.kt` + định giá Portfolio & `Balance exposed` bằng CoinGecko + hỗ trợ tạo lệnh SPL `Revoke` opcode `5` sạch đi qua `TransactionReviewScreen` và ký MWA 2.0).

---

## 4. Lộ trình & Thứ tự Cổng thực thi Trên VPS (Strict Gating)

### Cổng 1 (BẮT BUỘC PASS TRƯỚC CỔNG 2) — Vertical Slice Proof
1. Thêm `androidx.webkit:webkit:1.12.1` vào `app/build.gradle.kts` (+ R8 keep cho `@JavascriptInterface`).
2. Thêm `signMessage` (và `signIn`) vào `WalletAdapterBridge` & `SeekerConnectWalletBridge` trong `wallet/SeekerWalletManager.kt`.
3. Tạo lõi `app/src/main/java/app/gatolana/mobile/browser/`: `SolanaProviderJs.kt`, `BrowserFirewallBridge.kt` (1 hàm `postMessage(requestJson)` + origin từ `webView.url`), `BrowserFirewallController.kt`, và `app/src/main/assets/demo_dapp.html` (phục vụ qua `WebViewAssetLoader`).
4. Pass `./gradlew --no-daemon --no-configuration-cache testDebugUnitTest assembleDebug` trước khi mở Cổng 2.

### Cổng 2 (4 Workstream song song sau khi qua Cổng 1)
- **WS-1 (`security/*` + `data/GateIntentParser.kt`):** `TransactionEconomicImpactAnalyzer.kt`, `FakeTokenDetector.kt`, `LocalDomainAnalyzer.kt`, `MessageSafetyAnalyzer.kt`, `AddressSafetyAnalyzer.kt`, `DemoRiskFixtures.kt`, nâng cấp `GateIntentParser.kt` (thêm `gmgn.ai`, `raydium.io`, `rugcheck.xyz`, `explorer.solana.com`, `axiom.trade`, `photon-sol.tinyastro.io`, `GateTarget.WebsiteCheck`) + JUnit tests.
- **WS-2 (`Wallet Exposure`):** Mở rộng `SolanaRpcClient.kt`, tạo `security/WalletExposureScanner.kt` & `wallet/SplRevokeInstructionBuilder.kt` + JUnit tests.
- **WS-3 (`UI & Navigation`):** `browser/ProtectedBrowserScreen.kt`, `browser/BrowserFirewallSheets.kt` (`SuspiciousWebsiteSheet`, `ConnectReviewSheet`, `MessageReviewSheet`, `TransactionImpactSheet`, Hero Demo Card `\$4,820.00 Balance exposed`, `TokenIdentityMismatchCard`), `ui/screens/DemoScenariosScreen.kt`, `ui/components/WalletExposureCard.kt`, cập nhật `MainActivity.kt`, `AppViewModel.kt`, `HistoryStore.kt`, `AndroidManifest.xml`, `GateActivity.kt`, `strings.xml` — giữ nguyên contrast `049acf2`, `WindowInsets` `3c1ab8f`, và `0` từ cấm AI.
- **WS-4 (`Worker Guard & Docs`):** `worker/src/services/domainGuard.ts`, `addressGuard.ts`, `worker/src/routes/guard.ts`, `worker/src/index.ts`, `worker/test/guard.test.ts` (chỉ nhận `host`, không nhận full URL), cập nhật `README.md` & `.maestro/*.yaml`.

### Cổng 3 (Tích hợp, Deploy Worker Live, Build Debug + Signed Release APKs & Audit)
- Hợp nhất sửa lỗi biên dịch nếu có, chạy `cd worker && npm run typecheck && npm test` + `npx wrangler deploy` (test sống `/v1/guard/domain`), chạy `verify-ui-no-ai-copy.mjs`, chạy `./gradlew testDebugUnitTest assembleDebug assembleRelease`, xuất cả Debug lẫn Signed Release APKs vào `/srv/workspace/reports/gatolana/`, xác thực `apksigner` & `verify-apk-no-secrets.mjs`, commit & push `origin/main`.
