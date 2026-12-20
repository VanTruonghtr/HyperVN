# HyperVN — Handoff (`v2.8.4`, `versionCode = 16` — Streaming `.bak` Patcher, Active Theme Translate & `.mrm` Hash Sync)

## Trạng thái mới nhất (`v2.8.4`)
- **GitHub Repo**: `https://github.com/VanTruonghtr/HyperVN` (nhánh `main`, đã loại trừ `keystore/`, `keystore.properties`, `local.properties`, `device_backups/`, `*.apk`, `*.jks`, `*.mp4`, `hypervn-vi-pack.zip`).
- **GitHub Release (`v2.8.4`)**: `https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.8.4`
  - **APK OTA**: `https://github.com/VanTruonghtr/HyperVN/releases/download/v2.8.4/HyperVN-v2.8.4-htr-signed.apk` (`12,437,124` bytes, `zipalign -c -P 16 4` = `0`, `apksigner` v3 verified `CN=htr, OU=HyperVN, O=htr, L=VN, C=VN`)
  - **Pack OTA**: `https://github.com/VanTruonghtr/HyperVN/releases/download/v2.8.4/hypervn-vi-pack.zip`
- **Kiểm thử tự động**: **60/60 tests passed, 0 failures, 0 errors** (Debug + Release + R8 `minifyReleaseWithR8` + `lintVitalRelease` + Robolectric Compose E2E + Visual QA PASS cả Dark & Light).
- **Danh tính ứng dụng**: `HyperVN`, `applicationId = "com.htr.hypervn"`, namespace `com.hypervi.app`, `versionCode = 16`, `versionName = "2.8.4"`, `STOCK_VERSION = "2.8.4"`.

## Toàn bộ thay đổi & lỗi đã sửa trong `v2.8.2` → `v2.8.4`
1. **Truyền tệp lớn dạng stream (`EmbeddedAdbManager.kt`, `FileAccessBridge.kt`)**:
   - Bổ sung `pullFileToLocal()`, `pushLocalFileAtomic()` và `fileSizeAndSha1()` dùng `cp` qua thư mục staging nội bộ (không đi qua Base64 stdout timeout 45s và không vượt trần Binder 1 MB của Shizuku).
2. **Nâng cấp `BakArchivePatcher.kt` & `BakToMtzConverter.kt` (tối đa 250 MB, không OOM)**:
   - Chuyển sang đọc/ghi **stream disk-to-disk** 2 lượt, giữ nguyên header nhị phân `MIUI BACKUP`, `db/`, `sp/`, `rights/`.
   - Hỗ trợ đầy đủ **POSIX USTAR `prefix`**, **GNU `@LongLink` (`'L'`)** và **PAX extended header (`'x'`)** — trước đây đường dẫn `.mrc`/`.mrm` > 100 byte bị cắt cụt đuôi và bỏ sót âm thầm.
   - Tự động **chèn các module hệ thống còn thiếu** (`.mrc` + `meta/<code>/<uuid>.mrm`) vào chủ đề phát hiện trong `.bak` và cập nhật `subResources` / `size` của `.mrm` cha mà vẫn giữ nguyên `onlineId`.
   - Đồng bộ `size`, SHA-1 `hash` và `updatedTime` của sub-resource `.mrm` (kể cả khi `.mrm` nằm trước `.mrc` trong TAR).
   - Phát hiện `.bak` bị nén/mã hóa (gzip/zlib/mật khẩu sao lưu) với thông báo tiếng Việt rõ ràng.
3. **Sửa `XiaomiThemeRepository.kt` & `StockVietsubThemeBuilder.kt`**:
   - Khắc phục `"can't load rsc"` (`onlineId = null`, không tự tham chiếu `"theme"`, tạo đủ `meta/<code>/<uuid>.mrm`).
   - Sửa `cloneThemeAsNewVietsub()` lấy `size` & SHA-1 thật của `.mrc` thay vì `ByteArray(0)`.
   - Sửa `injectLocalization()` đồng bộ `meta/<code>/<subId>.mrm` sau khi vá `.mrc` (hệ thống & MAML).
   - Sửa `restoreBackup()` không xóa lại tệp đã vừa khôi phục từ `fileEntries` nếu tệp đó cũng nằm trong `createdPaths`.
   - Sửa `findLatestThemeBackupBak()` dùng `ensurePrivilegedReady()`, sửa escape `\\n` và hỗ trợ tên tệp `*theme*.bak` / `*主题*.bak`.
   - Sửa `patchLatestThemeBackupBak()` dùng streaming pull/push + tự cập nhật kích thước trong `descript.xml` liền kề nếu có.
4. **Thêm tính năng "Dịch chủ đề đang áp dụng" (`MainViewModel.kt`, `ThemesScreen.kt`, `MainActivity.kt`)**:
   - Bổ sung `XiaomiThemeRepository.findActiveTheme()` và `MainViewModel.translateActiveTheme()`.
   - Thêm thẻ gọn **"Chủ đề đang áp dụng"** kèm nút **"Dịch chủ đề đang dùng"** ngay dưới bảng 1 chạm khi nhận diện được chủ đề đang chạy.
   - Sửa mô tả bảng 1 chạm khớp thực tế v2.8.4 (bảo toàn DRM chủ đề tải từ Kho), bỏ dấu `!` trong toast `.bak`, hỗ trợ xếp dọc nút `.bak` khi phóng chữ `>= 1.35f`.
5. **Dọn rác & kiểm thử**:
   - Xóa thư mục rác `Microsoft/` ở root workspace.
   - Sửa `HyperViEndToEndAndScreenshotTest` (khớp đường dẫn UUID + `38` `createdPaths`), mở rộng `BakArchivePatcherTest` (7 test: USTAR, GNU `@LongLink`, PAX, inject module thiếu, đồng bộ `.mrm` trước `.mrc`, từ chối `.bak` mã hóa, streaming file), bổ sung kiểm tra `size`/`hash` và `findActiveTheme` trong `StockVietsubThemeBuilderTest` (6 test).

## Lưu ý môi trường build
```powershell
$env:JAVA_HOME = 'C:\Users\Home\AppData\Local\AndroidBuildTools\jdk21'
$env:ANDROID_HOME = 'C:\Users\Home\AppData\Local\Android\Sdk'
.\gradlew.bat testDebugUnitTest assembleRelease --console=plain
```
