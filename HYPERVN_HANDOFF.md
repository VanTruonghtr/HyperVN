# HyperVN — Handoff (`v2.9.1`, `versionCode = 19` — Bulletproof `.mrm`/`.mrc` File I/O & Cached Metadata + Valid `.mtz` Slot Mapping)

## Trạng thái mới nhất (`v2.9.1`)
- **GitHub Repo**: `https://github.com/VanTruonghtr/HyperVN` (nhánh `main`, đã loại trừ `keystore/`, `keystore.properties`, `local.properties`, `device_backups/`, `*.apk`, `*.jks`, `*.mp4`, `hypervn-vi-pack.zip`).
- **GitHub Release (`v2.9.1`)**: `https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.9.1`
  - **APK OTA**: `https://github.com/VanTruonghtr/HyperVN/releases/download/v2.9.1/HyperVN-v2.9.1-htr-signed.apk` (`12,519,042` bytes, `zipalign -c -P 16 4` = `0`, `apksigner` v3 verified `CN=htr, OU=HyperVN, O=htr, L=VN, C=VN`)
- **Kiểm thử tự động**: **70/70 tests passed, 0 failures, 0 errors** (Debug + Release + R8 `minifyReleaseWithR8` + `lintVitalRelease` + Robolectric Compose E2E).
- **Danh tính ứng dụng**: `HyperVN`, `applicationId = "com.htr.hypervn"`, namespace `com.hypervi.app`, `versionCode = 19`, `versionName = "2.9.1"`, `STOCK_VERSION = "2.9.1"`.

## Thay đổi chính trong `v2.9.1`
1. **Sửa triệt để lỗi `"Không đọc được tệp .mrm gốc của chủ đề ..."`**:
   - `ThemeRecord.rawMrmJson` lưu sẵn nội dung `.mrm` đã đọc được ở bước `scanThemes()`, không còn vứt bỏ rồi đọc lại từ đầu dễ lỗi.
   - `EmbeddedAdbManager`:
     - `readFile()` chuyển sang đọc qua thư mục staging nội bộ (`extDir.mkdirs()` + `cp -f || cat >`), fallback `base64`/`toybox base64` kèm `decodeBase64Payload()` lọc sạch dòng cảnh báo stderr/PTY.
     - `pullFileToLocal()`, `pushLocalFileAtomic()` và `writeFileAtomic()` luôn gọi `extDir.mkdirs()` và fallback `cat >` khi `cp` bị chặn.
     - Bổ sung `readTextFile()` có thêm tầng fallback `cat <path> 2>/dev/null`.
   - `FileAccessBridge`: nối chuỗi fallback đầy đủ cho `readFile()` / `readTextFile()` (direct I/O → Embedded ADB → Shizuku Binder → Shizuku staging `copyFile` tránh trần 1 MB), luôn gọi `extDir.mkdirs()`.
   - `XiaomiThemeRepository`: bổ sung `readThemeMrmJson()` (ưu tiên đọc live qua `bridge.readTextFile()`, fallback `rawMrmJson` đã cache) dùng chung cho `translateThemeToBackupAndMtz()` và `cloneThemeAsNewVietsub()`. Chuyển toàn bộ các lệnh đọc `.mrm` phụ và `descript.xml` sang `readTextFile()`.
2. **Làm sạch metadata `.mrm` cha & ánh xạ chuẩn slot trong `.mtz`**:
   - Dọn các trường Store cũ (`hash`, `metaPath`, `contentPath`, `parentResources`, `isBackUpVersion`, `themeType`, `modulePath`) trong `.mrm` cha của bản chủ đề đã dịch.
   - `StockVietsubThemeBuilder.resolveMtzEntryName()` ánh xạ đúng `wallpaper`, `lockwallpaper`, `boots`, `bootaudio`, `gadgets/*.mtz`, `icons`, `lockscreen` và bỏ qua blob không phải ZIP khi đóng gói `.mtz` (trong `.bak` vẫn giữ nguyên 100%).
   - Thêm thẻ `<platform>` vào `description.xml`.
3. **Chống giật màn hình khi đổi ngôn ngữ hệ thống**:
   - Bổ sung `locale|layoutDirection` vào `android:configChanges` của `MainActivity`.
4. **Kiểm thử hồi quy mới**: `decodeBase64Payload_ignoresStderrNoiseAndDecodesUtf8Json` (`EmbeddedAdbShellAndMdnsTest`), `translateThemeToBackupAndMtzSucceedsUsingCachedRawMrmJsonWhenLivePathMissing` & `resolveMtzEntryNameMapsWallpapersGadgetsAndSkipsInvalidBlobs` (`StockVietsubThemeBuilderTest`).

## Thay đổi chính trong `v2.9.0`
1. **Thống nhất luồng dịch cho MỌI chủ đề (đang dùng hoặc bất kỳ chủ đề nào trong danh sách)**:
   - Không còn sửa đè `.data/` làm hỏng DRM Store hay tạo file vô hình trong My Themes.
   - `StockVietsubThemeBuilder.StagedThemeBundle` + `buildMtzFileFromStagedBundle()` stream từ đĩa sang `.mtz` và `.bak` (không OOM dù theme có icon/màn hình khóa 40+ MB).
   - `XiaomiThemeRepository.translateThemeToBackupAndMtz()`:
     1. Giữ nguyên icon/wallpaper/lockscreen/preview gốc + dịch MAML + bổ sung 20 module tiếng Việt Sáng & Tối.
     2. Xuất trực tiếp `Download/<TenTheme>_Vietsub.mtz` (có MediaScanner + fallback ADB/Shizuku).
     3. Nếu đã có bản sao lưu Themes gốc trên máy, tự động nhân bản thành bản sao lưu mới trong `MIUI/backup/AllBackup/<yyyyMMdd_HHmmss>/` chứa **chính chủ đề vừa dịch**, đăng ký thẳng vào SQLite `db/<name>.db` và cập nhật `descript.xml`.
   - `translateMtzUri()` cũng xuất trực tiếp ra `Download/<TenTheme>_Vietsub.mtz`.
2. **Thẻ hướng dẫn nhập/khôi phục 1 chạm (`DeliveredThemeGuideCard` trên `ThemesScreen.kt`)**:
   - Hiển thị ngay tên chủ đề mới, đường dẫn `Download/<TenTheme>_Vietsub.mtz`, thư mục sao lưu mới (nếu có).
   - Nút 1 chạm: **Mở Sao lưu để Khôi phục ngay** / **Mở Chủ đề để Nhập .mtz**, **Đóng gói vào Backup** (nếu chưa có bản sao lưu gốc) và **Xóa backup & Giữ**.
3. **Kiểm thử mới**: `translatesExistingThemeToStandaloneMtzWithoutModifyingOriginal` (`StockVietsubThemeBuilderTest`) và `addStagedThemeToBakFileStreamsFilesCleanly` (`BakArchivePatcherTest`).

## Thay đổi chính trong `v2.8.5`
1. **Tạo bản sao lưu mới từ bản gốc của máy (không sửa đè bản gốc hay DRM theme Store)**:
   - `ThemeBackupDbPatcher.kt`: tự động đọc schema SQLite trong `apps/com.android.thememanager/db/<name>.db` (gồm `PRAGMA wal_checkpoint(TRUNCATE)`), nhân bản dòng mẫu để chèn chủ đề độc lập `hypervn_stock_vietsub_v1` + 20 module con (`online_id`/`rights_path` = `NULL`, `bought = 1`, `price = 0`, đúng `size` & SHA-1).
   - `MiuiBackupDescriptBuilder.kt`: nhân bản `descript.xml` chỉ giữ gói `com.android.thememanager`, cập nhật đúng `<date>`, `<size>`, `<bakFileSize>`, `<pkgSize>` và giữ nguyên `<device>`, `<miuiVersion>`, `<bakVersion>`, `<brState>`, `<bakFile>`.
   - `BakArchivePatcher.kt` & `BakToMtzConverter.kt`: hỗ trợ giải nén & nén lại **zlib `ANDROID BACKUP` (`compression=1`)**, thêm `addStandaloneThemeToBakFile()` giữ nguyên byte-for-byte mọi theme Store + `rights/`, chèn chủ đề Việt hóa mới + DB đã vá (idempotent, chạy lại không trùng entry).
2. **Xuất `.mtz` trực tiếp ra `Download/HyperVN_Stock_Vietsub.mtz`** (kèm MediaScanner notify & fallback đẩy qua ADB/Shizuku nếu bị Scoped Storage chặn).
3. **Nút 1 chạm `3. Xóa backup tạm & Giữ theme`**:
   - Thêm `deleteDirectoryRecursive()` có allowlist an toàn (chỉ cho phép thư mục con trong `/storage/emulated/0/MIUI/backup/AllBackup/` hoặc thư mục app).
   - Xóa đúng thư mục sao lưu tạm do HyperVN tạo (giữ nguyên `Download/HyperVN_Stock_Vietsub.mtz` và các bản backup khác), đồng thời bật khóa nền `ThemeManager` chống đặt lại.
4. **Kiểm thử mới**: `ThemeBackupDbPatcherTest` (1 test SQLite thật trên Robolectric), `MiuiBackupDescriptBuilderTest` (2 test), mở rộng `BakArchivePatcherTest` (9 test gồm zlib round-trip & `addStandaloneThemeToBakFile` idempotent).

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
