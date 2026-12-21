# Xiaomi VN Fixer

Ứng dụng Android cho điện thoại **Xiaomi / HyperOS nội địa Trung Quốc** (không cần root, giữ nguyên Bootloader khóa để dùng **VNeID** và ứng dụng ngân hàng an toàn).

## Tính năng chính
- **ADB không dây tích hợp sẵn**: không cần cài Shizuku rời; cấu hình ghi trực tiếp vào hệ thống nên tắt app không bị về như cũ.
- **Việt hóa & xóa sạch chữ Trung**: đặt hệ thống gốc `en-US,vi-VN` (ngắt rơi về chữ Trung trên framework Xiaomi), tự động ép `vi-VN` cho toàn bộ app người dùng & Google Apps, ép `en-US` cho 100% gói hệ thống Xiaomi, kèm tùy chọn ẩn an toàn các app nội địa thuần chữ Trung (*App Vault, XiaoAI, Taplus, Quảng cáo MIUI*) và khôi phục lại 1 chạm.
- **Fix thông báo chuyên sâu HyperOS**: ghi Google Push (`gms`/`gsf`/`ims`/`vending`) và ứng dụng chat/ngân hàng vào `MILLET_NO_RESTRICT_APP`, khóa quyền tự ghi đè của `com.miui.powerkeeper` (không gỡ app, 0% bootloop), tắt `cached_apps_freezer` & Deep Doze, kèm lối tắt *Autostart*, *Tiết kiệm pin*, *Kiểm tra FCM* (`*#*#426#*#*`) và *Tắt Tùy chọn nhà phát triển* cho VNeID.
- **Theme trên máy**: mở nhanh kho *Chủ đề Xiaomi* và quản lý/áp dụng file `.mtz` có sẵn trong bộ nhớ máy.
- **Cập nhật OTA công khai qua GitHub Releases**: tự kiểm tra bản mới kể cả khi dùng 4G; hỗ trợ cập nhật im lặng qua ADB nội bộ (`pm install -r`) hoặc Android `PackageInstaller`.

## Tải bản cài đặt (APK)
Tải bản mới nhất tại mục [Releases](https://github.com/dinh0107/xiaomi-vn-fixer/releases/latest).

## Phát hành bản mới lên GitHub Releases
```bash
./gradlew testDebugUnitTest assembleDebug --no-daemon
mv -f app/build/outputs/apk/debug/app-debug.apk ~/Downloads/XiaomiVNFixer_vX.Y.Z.apk
python3 update_server.py --export-json ~/Downloads/version.json
```
Sau đó tạo Release mới trên GitHub và đính kèm 2 file `XiaomiVNFixer_vX.Y.Z.apk` + `version.json`.
