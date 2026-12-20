# HyperVN — Handoff (`v2.8.0`, `versionCode = 12` — Root-Cause Fix & Live GitHub OTA)

## Trạng thái mới nhất (`v2.8.0`)
- **GitHub Repo**: `https://github.com/VanTruonghtr/HyperVN` (nhánh `main`, đã loại trừ `keystore/`, `keystore.properties`, `local.properties`, `device_backups/`, `*.apk`, `*.jks`, `*.mp4`, `hypervn-vi-pack.zip`).
- **GitHub Release (`v2.8.0`)**: `https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.8.0`
  - **APK OTA**: `https://github.com/VanTruonghtr/HyperVN/releases/download/v2.8.0/HyperVN-v2.8.0-htr-signed.apk` (`12.387.978` bytes, SHA-256 `8a90ea61e6389781ee1290383cf919c1068f77fe8451f402fd8ad7ec35ef2833`)
  - **Pack OTA**: `https://github.com/VanTruonghtr/HyperVN/releases/download/v2.8.0/hypervn-vi-pack.zip` (`31.713` bytes, 20 module / 633 chuỗi Cài đặt gộp HyperOS 1–4, SHA-256 `0268fd5d349154bf9550e1704201101247830d6c8df3537f3f159df5fbcc96ba`)
- **App OTA API**: `AppUpdateChecker.DEFAULT_RELEASES_API = "https://api.github.com/repos/VanTruonghtr/HyperVN/releases/latest"` (tải thẳng asset `.apk`).
- **APK ký `htr`**: `d:\HyperVN\HyperVN-v2.8.0-htr-signed.apk` (`12.387.978` bytes, `apksigner` v3 verified, `CN=htr, OU=HyperVN, O=htr, L=VN, C=VN`).
- **Tương thích trang nhớ 16 KB (Android 16/17 · Snapdragon 8 Elite Gen 5)**: `zipalign -c -P 16 4` exit `0`.
- **Danh tính ứng dụng**: `HyperVN`, `applicationId = "com.htr.hypervn"`, namespace `com.hypervi.app`, keystore `keystore/hypervn-htr.jks`, `minSdk = 29`, `targetSdk = 35`, `QUERY_ALL_PACKAGES` enabled.
- **Kiểm thử tự động**: **51/51 tests passed, 0 failures, 0 errors** (Debug + Release + R8 `minifyReleaseWithR8` + `lintVitalRelease` + Robolectric Compose E2E).
  - `EmbeddedAdbShellAndMdnsTest`: 9/9 passed (framed `exec:sh` & PTY `shell:` `\r\n` parsing, sentinel stop before EOF, `LocalAdbMdnsDiscovery` IPv6 `%wlan0` & foreign LAN rejection, `127.0.0.1` loopback-first candidate order, `shouldRetryDroppedSocket`, RemoteInput `mã cổng` parsing).
  - `BloatwareDeepScannerTest`: 7/7 passed (catalog `v2026.12.3` 174 gói, 0 trùng `PROTECTED_CORE_PACKAGES`, Toybox `ServiceRecord{` `\r\n` snapshot parser, batched `.mrm`/`.mrc` `\r\n` parsers, `selectBestThemeDataRoot`, `MrmFileParser` fallback).
  - `HyperOsToolsUnitTest`: 10/10 passed.
  - `HyperVnV22FeaturesTest`: 3/3 passed.
  - `MamlThemeTranslatorTest`: 6/6 passed.
  - `FormatPlaceholderValidatorTest`: 5/5 passed.
  - `StockVietsubThemeBuilderTest`: 4/4 passed (`STOCK_VERSION = "2.8.0"`).
  - `MrmFileParserTest`: 3/3 passed.
  - `ThemeXmlMergerAndMrcTest`: 2/2 passed.
  - `HyperViEndToEndAndScreenshotTest`: 1/1 passed.
- **R8 & UI hygiene**: `Spake2Context` / `Spake2Role` / `io.github.muntashirakon.crypto.**` preserved in `mapping.txt`; `0` hardcoded `Color(0x...)` outside `Theme.kt`.

## Toàn bộ lỗi gốc đã sửa dứt điểm trong `v2.8.0`
1. **Lõi shell ADB bị treo / tự ngắt trên mọi lệnh (`EmbeddedAdbManager.kt`)**:
   - Phát hiện lỗi kép trong bytecode `libadb-android:3.1.1`: `AdbStream.read()` bỏ qua `mPendingClose` (treo đến hết timeout khi lệnh chạy nhanh) và ném `IOException("Stream closed.")` ở cuối luồng bình thường khiến code cũ nhầm là rớt mạng và gọi `disconnect()`.
   - Phát hiện `AdbProtocol.generateOpen()` cấp phát `ByteBuffer` theo số ký tự thay vì số byte UTF-8 và bị giới hạn payload khi gửi script nhiều dòng/24 KB.
   - Chuyển sang giao thức **`exec:sh` đóng khung heredoc** (tự fallback `shell:` PTY nếu thiết bị từ chối), cắt đọc **ngay khi gặp dòng sentinel kết thúc** trước EOF, có watchdog timeout riêng, loại bỏ `\r\n`, hạ ngưỡng copy file nhanh xuống 16 KB và chia Base64 fallback còn 8 KB.
2. **Deadlock `AbsAdbConnectionManager.mLock` & hỏng `PrivateKey` (`EmbeddedAdbManager.kt`)**:
   - Thiết lập `setTimeout(4_500L, MILLISECONDS)` và `setThrowOnUnauthorised(true)` (mặc định cũ của `libadb` là `Long.MAX_VALUE` khiến `connect()` treo vĩnh viễn).
   - Bỏ chèn `Conscrypt` toàn cục ở vị trí 1 (tránh ảnh hưởng HTTPS/CA; `libadb` tự nạp qua reflection).
   - Lưu `cachedPrivateKeyBytes` và cấp `PrivateKey` mới mỗi lần gọi `getPrivateKey()` để `AdbConnection.close()` không thể hủy khóa singleton.
3. **mDNS lỗi trên Android 14–17 / HyperOS 2–4 (`LocalAdbMdnsDiscovery.kt`)**:
   - Thay `AdbMdns` cũ bằng `LocalAdbMdnsDiscovery`: API 34+ dùng `NsdManager.registerServiceInfoCallback` + `hostAddresses`; API 30–33 xếp hàng `resolveService` tuần tự + tự retry khi `FAILURE_ALREADY_ACTIVE`.
   - Làm mới danh sách IP cục bộ động trên từng callback, lọc bỏ máy khác trong mạng LAN, ưu tiên kết nối `127.0.0.1` trước.
   - Không tắt mDNS khi hộp thoại ghép nối đóng nếu thông báo nhập 6 số vẫn đang hoạt động; thêm nút **Hủy** trên thông báo, hỗ trợ nhập `mã cổng` (ví dụ `482910 38412`) và tự mở ô nhập cổng thủ công khi không tự dò được.
   - Sửa `proguard-rules.pro` giữ nguyên `io.github.muntashirakon.crypto.**` (JNI `Spake2Context` / `Spake2Role`).
4. **Bộ quét app rác & dịch vụ nền bị rơi dữ liệu (`BloatwareCleanerEngine.kt`, `AndroidManifest.xml`, `xiaomi_bloatware.json`)**:
   - Thêm quyền `QUERY_ALL_PACKAGES` để fallback `PackageManager` thấy đầy đủ ứng dụng thay vì chỉ ~15 gói trong `<queries>`.
   - Sửa lệnh `dumpsys activity services | grep -o 'ServiceRecord{[^}]*' || true` (tránh exit code `1` làm vứt bỏ toàn bộ `pm list packages`), parse bằng `parseDevicePackageSnapshotOutput()` xử lý `\r\n`.
   - Mở rộng kho `xiaomi_bloatware.json` (`v2026.12.3`) thêm 11 gói rác HyperOS 2/3/4 (174 gói), bảo vệ thêm các app người dùng phổ biến (`com.zing.*`, Messenger, Facebook, Telegram, WhatsApp, WeChat) và hiển thị tên app dễ hiểu cho mục quét sâu.
5. **Bộ quét chủ đề `.mrm` / `.mrc` bỏ sót theme (`FileAccessBridge.kt`, `XiaomiThemeRepository.kt`, `MrmFileParser.kt`)**:
   - Dò tất cả đường dẫn `XIAOMI_DATA_ROOT_CANDIDATES` bằng `probeThemeDataRoots()` và chọn thư mục có nhiều tệp `.mrm` nhất thay vì dừng ở thư mục rỗng đầu tiên.
   - `batchReadMrmFiles()` dùng `find -maxdepth 2 -name '*.mrm'`, luôn parse khi có marker `MRM_BATCH_MARKER` và loại `\r\n`.
   - `MrmFileParser` fallback `localId` sang `onlineId` / tên tệp `.mrm` và nhận bất kỳ key ngôn ngữ nào trong `titles`.
6. **Đồng bộ trạng thái & trải nghiệm (`MainViewModel.kt`, `ToolsScreen.kt`, `MainActivity.kt`)**:
   - Thay `refreshEnvMutex.tryLock()` / `refreshToolsMutex.tryLock()` (bỏ mất lần quét sau khi kết nối) bằng hàng đợi gộp `pendingEnvRefresh` / `pendingToolsRefresh`.
   - Thêm `isScanningTools` để nút `"Quét lại"` hiển thị `"Đang quét..."` và hiện toast tổng kết sau khi quét thủ công.
   - Bổ sung trạng thái mDNS, cổng ghép nối/kết nối, `ADB Last Error` và số liệu quét bloatware vào báo cáo chẩn đoán (`An toàn → Sao chép`).

## Lưu ý môi trường build
```powershell
$env:JAVA_HOME = 'C:\Users\Home\AppData\Local\AndroidBuildTools\jdk21'
$env:ANDROID_HOME = 'C:\Users\Home\AppData\Local\Android\Sdk'
.\gradlew.bat testDebugUnitTest assembleRelease --console=plain
```
