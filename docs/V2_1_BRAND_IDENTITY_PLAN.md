# Kế hoạch bổ sung v2.1 — Gatolana Brand Identity ("The Gate") & Animated App Launch (Bản VPS `/srv/workspace/gatolana`)

> [!IMPORTANT]
> **Concept đã chốt:** Khóa trực tiếp theo bản thiết kế **Gatolana — The Gate** (`branding/reference-the-gate.jpg`: chữ **G** hình học gồm 2 mảng xanh cắt chéo góc 45° ở dưới-trái + đầu điểm **cyan** trên thanh ngang giữa). Vẽ vector 3-path sạch bằng tay/tọa độ, kiểm tra ở mọi kích thước (`24px`, `48px`, `108px`, `512px`), thay sạch icon Android + Web + dApp Store, và dựng animation mở app bằng Compose `Canvas`.

---

## 0. Đường Dẫn & Công Cụ Trên VPS `192.168.2.5`

- **Repository:** `/srv/workspace/gatolana`
- **Ảnh tham chiếu gốc:** `/srv/workspace/gatolana/branding/reference-the-gate.jpg`
- **Công cụ render vector & ảnh đã cài trên VPS:** `rsvg-convert` (`librsvg2-bin`), `cwebp` (`webp`), `python3` + `PIL` (`python3-pil`).
- **Phạm vi kiểm thử VPS vs Windows `emulator-5554`:**
  - **Trên VPS:** Render kiểm thử PNG `24/48/108/512/1024px`, tạo trọn bộ `branding/*`, cập nhật Adaptive Icon + `ic_launcher_monochrome.xml` + `mipmap-*/ic_launcher*.webp`, cập nhật `worker/public/favicon.png` & `icon.svg`, `dapp-store/assets/icon.svg` & `icon-512.png`, cài `core-splashscreen:1.0.1`, viết `GatolanaLaunchOverlay.kt` + `LaunchIntroPolicy.kt` + `LaunchIntroPolicyTest.kt`, chạy `testDebugUnitTest`, `verify-ui-no-ai-copy.mjs`, `verify-apk-no-secrets.mjs`, deploy Worker và build Debug + Signed Release APKs vào `/srv/workspace/reports/gatolana/`.
  - **Trên Windows PC (`emulator-5554`):** Sau khi tải APK từ VPS về cài lên máy ảo, chạy Giai đoạn 5 QA tương tác (`screenrecord` `qa/recordings/gatolana-launch.mp4`, trích frame `0.1s..1.8s`, test negative cases qua `ACTION_VIEW` & `FakeWallet`).

---

## 1. Đặc tả hình học (3-Path Vector Spec)

1. **`upperGatePath` (`#2457E6`):** Cung tròn chữ **G** phía trên và bên trái, đầu phải bo mềm phẳng ngang, cắt chéo sắc nét góc **~45°** ở góc dưới-trái (~7h30).
2. **`lowerGatePath` (`#1539A8`):** Bắt đầu ngay sau khe cắt chéo `#F5F7FB` (độ rộng khe ~3.5%–4.5% đường kính trên lưới `512×512` để rõ ngay cả ở `24px`), vòng qua đáy lên cạnh phải và bẻ ngang vào tâm tạo thanh ngang chữ **G**.
3. **`cyanTipPath` (`#54C8FF`):** Mảng cong bo tròn bên trái thanh ngang trung tâm.
4. **Nền & Wordmark:** Nền sáng `#F5F7FB`, wordmark `Gatolana` `#111827`, không slogan.
5. **Android Safe-zone (`108dp`):** Đặt biểu tượng G gọn trong vùng trung tâm `62dp–64dp` (căn quang học nhẹ) để không bị cắt trên mask **Circular**, **Squircle**, hay **Rounded Square**; `ic_launcher_monochrome.xml` giữ rõ khe cắt 45° cho Android 13+.

---

## 2. Cấu trúc đồng bộ hệ thống & Animation

### Giai đoạn 1–2 (`branding/` & `app/src/main/res/`)
- `branding/concepts/` (2–3 biến thể độ dày nét / độ rộng khe cắt 45°, render PNG `24px`, `48px`, `108px`, `512px` nền `#F5F7FB` & `#0F172A`)
- `branding/{gatolana-symbol.svg, gatolana-wordmark.svg, gatolana-logo-light.svg, gatolana-logo-dark.svg, gatolana-icon-512.png, gatolana-icon-1024.png}`
- `app/src/main/res/drawable/{ic_launcher_foreground.xml, ic_launcher_background.xml, ic_launcher_monochrome.xml, ic_splash_blank.xml}`
- `app/src/main/res/mipmap-anydpi/{ic_launcher.xml, ic_launcher_round.xml}` + toàn bộ `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.webp` mới render từ SVG qua `rsvg-convert` + `cwebp` (xóa sạch template mặc định cũ).

### Giai đoạn 3 (SplashScreen + `GatolanaLaunchOverlay.kt` + `LaunchIntroPolicy.kt`)
- Thêm `androidx.core:core-splashscreen:1.0.1` vào `app/build.gradle.kts`.
- `Theme.Gatolana.Starting` (`parent="Theme.SplashScreen"`, `windowSplashScreenBackground = #F5F7FB`, `windowSplashScreenAnimatedIcon = @drawable/ic_splash_blank`, `postSplashScreenTheme = @style/Theme.Gatolana`) áp dụng **chỉ cho `MainActivity`** (`GateActivity` giữ `Theme.Gatolana.GateSheet`).
- Gọi `installSplashScreen()` đầu `MainActivity.onCreate()`, tải dữ liệu `AppViewModel` song song không delay giả.
- `GatolanaLaunchOverlay.kt` (Compose `Canvas` 1.5–1.8s, `FastOutSlowInEasing`, không xoay, không slogan, không spinner):
  - `0–200ms`: Nền `#F5F7FB`, `upperGatePath` & `lowerGatePath` hiện nhẹ tách dọc trục 45° (`±14dp`).
  - `200–600ms`: Hai cánh xanh trượt mượt khép thành chữ **G** giữ khe cắt 45°.
  - `600–1000ms`: Điểm **Electric Cyan `#54C8FF`** trượt ngang từ phải qua khe mở vào khớp đầu thanh ngang.
  - `1000–1300ms`: Logo ổn định (nhấn sáng nhẹ ở đầu cyan rồi dịu về tĩnh).
  - `1300–1600ms`: Wordmark `Gatolana` (`#111827`) trượt lên nhẹ `8dp → 0dp`, `alpha 0 → 1`.
  - `1600–1800ms`: Overlay mờ dần lộ màn Home đã tải sẵn.
- `LaunchIntroPolicy.kt` (kèm `LaunchIntroPolicyTest.kt`): CHỈ chạy intro khi cold launch từ Launcher (`savedInstanceState == null` + `ACTION_MAIN` + `CATEGORY_LAUNCHER`), không có payload đính kèm, không quay lại từ ví MWA, và `ANIMATOR_DURATION_SCALE > 0f`. Bỏ qua 100% với `ACTION_VIEW`, `ACTION_SEND`, `ACTION_PROCESS_TEXT`, QR/tx review, quay lại từ ví, hoặc bật giảm chuyển động.

### Giai đoạn 4 (Đồng bộ điểm chạm)
- Android Launcher Icon + Monochrome + Splash + Home header icon (`24dp` cạnh `Gatolana`)
- `worker/public/favicon.png` + `worker/public/icon.svg`
- `dapp-store/assets/icon.svg` + `dapp-store/assets/icon-512.png`
