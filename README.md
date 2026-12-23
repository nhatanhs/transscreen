# ScreenDialogueTranslator

Dịch thoại game/manga trên màn hình Android sang tiếng Việt bằng một nút nổi.

## Build APK

Mã nguồn **chưa được build thành APK lần nào**. Chọn một trong hai cách:

**Cách 1: máy của bạn (Android Studio)**
1. Cài Android Studio, mở thư mục này và chờ Gradle Sync (Android Studio tự tạo `local.properties`).
2. Mở Terminal trong Android Studio:
   - Windows: `.\gradlew.bat assembleDebug`
   - macOS/Linux: `./gradlew assembleDebug`

**Cách 2: GitHub tự build (không cần cài gì)**
1. Tạo repository mới trên GitHub và đẩy toàn bộ thư mục này lên (gồm cả thư mục ẩn `.github`).
2. Vào tab **Actions** → **Build APK** → chờ chạy xong → tải artifact **app-debug**.

## Cài lên điện thoại

    adb install -r app/build/outputs/apk/debug/app-debug.apk

Nếu bản mới do GitHub build báo lỗi chữ ký, hãy gỡ bản cũ trước (`adb uninstall com.screendialogue.translator`).

## Cách dùng

1. Mở app, cấp quyền hiển thị nổi, dán API key, chọn ngôn ngữ.
2. Nên bấm **Tải model Offline** trước để có dự phòng khi Gemini chạm limit.
3. Bấm **Bật nút dịch nổi** và cho phép chụp **toàn bộ màn hình**.

| Cử chỉ | Tác dụng |
|---|---|
| Chạm | Dịch một lần, hoặc tạm dừng/tiếp tục Auto |
| Nhấn giữ 0,5 giây | Khoanh vùng khung thoại |
| Chạm đúp | Tắt Auto, xóa vùng, ẩn bản dịch |

Viền nút: trắng = toàn màn hình, vàng = đã khóa vùng, xanh = Auto, đỏ = chạm limit, đang dùng Offline.

## Những giới hạn cần biết

- **Model Gemini:** `gemini-2.5-flash` đã ngừng từ 1/12/2026; `gemini-2.5-flash-lite` chỉ dành cho tài khoản từng dùng dòng 2.5. Mặc định là `gemini-3.5-flash-lite`.
- **Xoay key:** giới hạn của Gemini tính theo *project*, không theo key. Nhiều key cùng một project không tăng thêm quota.
- **Độ đục ở Auto:** Android 12+ chỉ cho chạm xuyên qua lớp phủ có độ đục tối đa 80%, nên chữ gốc có thể mờ mờ phía sau.
- **Nhấp nháy ở Auto:** lớp dịch phải ẩn trong chốc lát mỗi chu kỳ để chụp được chữ gốc.
- **Chữ dọc:** ML Kit nhận diện chữ dọc Nhật/Trung còn yếu, manga có thể sai nhiều hơn game.
- **Khóa màn hình / xoay màn hình:** khóa máy có thể kết thúc phiên chụp (bật lại trong app); xoay máy sẽ xóa vùng đã khoanh.
- **Game chặn chụp màn hình** (FLAG_SECURE) sẽ cho ảnh đen, không dịch được.

## Cấu trúc

    core/       Logic thuần Kotlin, có unit test (gom khung, chống chữ chạy, xoay key, giao thức Gemini)
    ocr/        ML Kit OCR và DialogueBoxMerger
    capture/    MediaProjection
    overlay/    Nút nổi, màn khoanh vùng, lớp dịch
    translate/  Gemini, ML Kit Translation, cache, fallback
    service/    Foreground service và vòng lặp Auto

Chạy test: `./gradlew testDebugUnitTest`
