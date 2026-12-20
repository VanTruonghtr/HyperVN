# HyperVN (`v2.8.0`)

Ứng dụng Android (Kotlin + Jetpack Compose, `minSdk = 29`, `targetSdk = 35`) giúp Việt hóa giao diện **Xiaomi HyperOS 1–4** (bao gồm HyperOS 4 / Android 17), dọn rác & dịch vụ nền an toàn, kích hoạt dịch vụ Google cơ bản, sửa trễ thông báo Zalo/Messenger/FCM và chống đặt lại chủ đề — **tích hợp sẵn Wireless ADB không cần cài Shizuku ngoài**.

## Tính năng chính (`v2.8.0`)

- **Lõi Wireless ADB tích hợp (`EmbeddedAdbManager` + `LocalAdbMdnsDiscovery`)**:
  - Tự dò cổng mDNS chuẩn Android 11–17 (`registerServiceInfoCallback` trên API 34+, hàng đợi tuần tự trên API 30–33), ưu tiên `127.0.0.1` loopback, hỗ trợ nhập mã 6 số trực tiếp trên thanh thông báo.
  - Giao thức `exec:sh` đóng khung heredoc (tự fallback `shell:` PTY) ổn định, chống treo EOF và chống báo thành công giả (`ShellOutputGuard`).
- **Việt hóa 1 chạm & Chủ đề Gốc HyperOS**:
  - Tích hợp 20 module (1.586 chuỗi tiếng Việt, trọng tâm Cài đặt cho HyperOS 1–4), hỗ trợ cả Chế độ sáng và Chế độ tối.
  - Tự động sao lưu tệp `.mrc` / `.mrm` gốc kèm SHA-256, hỗ trợ dịch `.mtz`, chuyển đổi `.bak` → `.mtz`, và dịch tên/MAML tiếng Trung.
- **Dọn rác, Google & Sửa thông báo**:
  - Quét sâu `174` gói rác/dịch vụ nền nội địa + bảo vệ cứng các gói lõi hệ thống (`PROTECTED_CORE_PACKAGES`).
  - Bật Google Basic Services (`google_core_control`, GMS, GSF, CH Play) và cài trực tiếp `.apk` / `.apks` / `.xapk`.
  - Mở khóa AppOps ẩn Xiaomi (`10008`/`10021`/`10020`/`10017`/`10053`), Doze & Millet whitelist cho Zalo/Messenger/FCM.
- **Cập nhật OTA trực tiếp qua GitHub Releases**:
  - Kiểm tra bản APK mới tại `https://api.github.com/repos/VanTruonghtr/HyperVN/releases/latest` (tải thẳng tệp `.apk` từ Release asset).
  - Tải gói ngôn ngữ Việt hóa OTA trực tiếp tại `https://github.com/VanTruonghtr/HyperVN/releases/latest/download/hypervn-vi-pack.zip`.

## Biên dịch & Kiểm thử

Yêu cầu JDK 21 và Android SDK 35 (`local.properties`, `keystore.properties` và `keystore/` không được đưa lên Git).

```powershell
$env:JAVA_HOME = "C:\Users\Home\AppData\Local\AndroidBuildTools\jdk21"
$env:ANDROID_HOME = "C:\Users\Home\AppData\Local\Android\Sdk"
.\gradlew.bat testDebugUnitTest assembleRelease --console=plain
```

Tệp APK phát hành được ký bằng cấu hình `keystore.properties` hoặc các biến môi trường `HYPERVN_STORE_PASSWORD`, `HYPERVN_KEY_ALIAS`, `HYPERVN_KEY_PASSWORD`.
