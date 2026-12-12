# PhoneKeys – bàn phím ảo Bluetooth để chơi game

Biến điện thoại thành bàn phím Bluetooth cho **Android TV** và **iPad** (cũng dùng được với PC).

```
Điện thoại Android ──(Bluetooth HID)──────────────────────▶ Android TV / iPad
iPhone ──(BLE)──▶ mạch ESP32 "PhoneKeys Bridge" ──(BLE HID)──▶ Android TV / iPad
```

* **Android** tự làm bàn phím Bluetooth được (API `BluetoothHidDevice`, Android 9+).
* **iPhone** thì không: iOS cấm app làm thiết bị bàn phím, kể cả khi cài qua SideStore.
  Vì vậy cần một mạch **ESP32** (~80–150k) làm cầu nối: iPhone gửi phím cho ESP32, ESP32 đóng vai bàn phím.
* TV/iPad chỉ thấy một **bàn phím thật**, không cần cài gì.

| Thư mục | Nội dung |
|---|---|
| `android/` | App Android (Kotlin, không thư viện ngoài) |
| `ios/` | App iOS (SwiftUI), build ra `.ipa` để cài bằng SideStore |
| `esp32-bridge/` | Firmware ESP32 (PlatformIO / Arduino, NimBLE-Arduino 2.x) |
| `.github/workflows/build.yml` | Build tự động cả ba trên GitHub |

Tính năng chung: 2 bố cục (**Game**: cụm WASD + mũi tên + F1–F6; **Full**: bàn phím đầy đủ để chat),
giữ nhiều phím cùng lúc (tối đa 6 phím + Shift/Ctrl/Alt), trượt ngón giữa các phím, rung khi bấm,
tự nhả hết phím khi rớt kết nối hoặc thoát app.

---

## 1. Build không cần máy Mac (GitHub Actions)

1. Tạo repo mới trên GitHub, đẩy toàn bộ thư mục này lên (repo riêng tư cũng được).
2. Vào tab **Actions** → workflow **Build PhoneKeys** sẽ tự chạy (hoặc bấm *Run workflow*).
3. Chạy xong (~5–10 phút), tải ở mục **Artifacts**:
   * `PhoneKeys-android` → `app-release.apk`
   * `PhoneKeys-ios` → `PhoneKeys.ipa`
   * `PhoneKeys-esp32-firmware` → `firmware.bin` cho từng loại chip

Có máy tính thì build tại chỗ cũng được: Android Studio mở thư mục `android/`;
Mac thì `cd ios && xcodegen generate` rồi mở `PhoneKeys.xcodeproj`.

## 2. Android → TV / iPad (không cần ESP32)

1. Cài `app-release.apk`, mở app, cấp quyền **Thiết bị ở gần / Bluetooth**.
2. Trên dòng trạng thái thấy *“Sẵn sàng”* là đã đăng ký bàn phím thành công.
3. Ghép đôi, chọn một trong hai cách:
   * **Từ điện thoại:** mở *Bluetooth* trên TV/iPad cho nó đang ở chế độ tìm kiếm, rồi trên app bấm **Kết nối**
     → chọn tên TV/iPad trong danh sách *(mới)* → xác nhận mã ghép trên cả hai máy.
   * **Từ TV/iPad:** trên app bấm **Cho tìm thấy**, rồi trên TV/iPad vào cài đặt Bluetooth, chọn tên điện thoại.
4. Các lần sau chỉ cần mở app → **Kết nối** → chọn máy *(đã ghép)*.

> Nếu app báo *“không hỗ trợ HID Device”* hoặc *“đăng ký thất bại”*: ROM máy đó đã tắt tính năng này
> (thường gặp trên vài máy Xiaomi/Oppo/Vivo cũ). Khi đó dùng cách ESP32 như iPhone.

## 3. iPhone → ESP32 → TV / iPad

### 3a. Nạp firmware ESP32
Mạch nào có BLE cũng được: **ESP32 DevKit** (rẻ nhất), **ESP32-S3**, **ESP32-C3**. *ESP32-S2 không có Bluetooth.*

* **PlatformIO (VS Code):** mở thư mục `esp32-bridge/`, chọn env đúng chip (`esp32`, `esp32-s3`, `esp32-c3`), bấm *Upload*.
* **Arduino IDE:** cài board *esp32 by Espressif*, cài thư viện **NimBLE-Arduino** (bản 2.x),
  tạo sketch mới, dán nội dung `src/main.cpp`, nạp.

Cắm ESP32 vào sạc dự phòng hoặc cổng USB của TV là chạy. Đèn LED trên mạch sáng = TV/iPad đã nhận bàn phím.

### 3b. Ghép ESP32 với TV/iPad
* **iPad:** Cài đặt › Bluetooth › chọn **PhoneKeys Bridge**.
* **Android TV:** Cài đặt › Điều khiển & phụ kiện › Thêm phụ kiện › **PhoneKeys Bridge**.

### 3c. Cài app iPhone bằng SideStore
1. Chép `PhoneKeys.ipa` vào iPhone (AirDrop, Files…).
2. Mở **SideStore** › *My Apps* › nút **+** › chọn file `.ipa`.
3. Mở app, cho phép Bluetooth. App tự tìm **PhoneKeys Bridge**, không cần ghép trong cài đặt iPhone.
4. Chấm trạng thái: 🔴 chưa thấy ESP32 · 🟠 đã nối ESP32 nhưng TV/iPad chưa nhận · 🟢 sẵn sàng chơi.

> ⚠️ **Đừng** ghép *PhoneKeys Bridge* trong cài đặt Bluetooth của **iPhone**, nếu không iPhone sẽ tự nhận nó làm bàn phím.
> App ký bằng tài khoản Apple miễn phí sẽ hết hạn sau 7 ngày: nhớ *Refresh* trong SideStore.

---

## Lưu ý khi chơi game

* **iPad:** chỉ game có hỗ trợ bàn phím mới nhận phím (ví dụ game port từ PC, emulator, Minecraft, Roblox…).
  Game chỉ có điều khiển cảm ứng sẽ không phản hồi: đó là giới hạn của iPadOS, không phải của app.
* **Android TV:** đa số game và app nhận bàn phím bình thường.
* Độ trễ: Android → TV khoảng 10–20 ms; iPhone → ESP32 → TV khoảng 15–30 ms.

## Tuỳ biến

* Sửa bố cục phím: `android/.../Layouts.kt` và `ios/Sources/Layouts.swift` (hai file giống nhau).
  Mỗi phím gồm nhãn, mã HID, vị trí `x, y` và kích thước `w, h` tính theo ô lưới.
* Đổi tên hiển thị Bluetooth: `DEVICE_NAME` trong `esp32-bridge/src/main.cpp`.
  Nếu đổi thì sửa luôn điều kiện `hasPrefix("PhoneKeys")` trong `ios/Sources/BLEBridge.swift`.

## Ý tưởng mở rộng
* Thêm chuột / touchpad (thêm collection Mouse vào HID descriptor).
* Cho app Android dùng cả chế độ ESP32 (cho máy bị ROM chặn HID).
* Trình chỉnh bố cục kéo-thả và lưu nhiều profile cho từng game.

## Bản 2 (iPhone + ESP32)

App iOS có đủ 7 trang như Android: phím game, bàn phím, F1–F12, phím tắt, touchpad, chuột bay (con quay),
tay cầm; có nút xoay màn hình và bố cục riêng cho màn dọc. Firmware ESP32 bản 2 giả lập cả bàn phím, chuột,
phím media và tay cầm.

* Nạp firmware mới (`esp32-bridge-*.bin`), rồi **xoá "PhoneKeys Bridge" khỏi Bluetooth của TV/iPad và ghép lại**
  (thiết bị đã đổi khai báo).
* Tay cầm chỉ dùng được trên Android TV; iPad không nhận tay cầm HID chung.
* Nút âm lượng làm click chỉ có trên Android (iOS không cho app đọc nút âm lượng).
