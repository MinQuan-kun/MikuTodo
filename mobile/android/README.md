# Miku Todo cho Android

Ứng dụng dùng Android System WebView để mở bản HTTPS của TodoApp. Cần Internet và WebView được cập nhật. Dữ liệu công việc dùng chung với Web qua tài khoản TodoApp. Trạng thái đăng nhập và tùy chọn giao diện được lưu riêng trên thiết bị.

## Cập nhật trong ứng dụng

Từ bản 3.1.3, app kiểm tra GitHub Releases sau khi mở, mỗi 6 giờ khi đang sử dụng và khi có mạng trở lại. Kiểm tra thất bại được thử lại sau 15 phút. Khi có bản Android chính thức mới hơn, thông báo mở màn hình cập nhật với ghi chú phiên bản. Bạn cũng có thể vào Cài đặt → Kiểm tra cập nhật hoặc dùng nút Kiểm tra cập nhật ở màn hình mất mạng. Thông báo Để sau sẽ tạm ẩn trong 24 giờ, nút cập nhật vẫn có sẵn.

Chọn Tải và cài cập nhật để tải APK vào vùng lưu riêng của ứng dụng. App kiểm tra SHA-256 từ GitHub, mã ứng dụng, phiên bản tăng dần và chứng chỉ ký trùng với bản đang cài. Android yêu cầu cho phép Miku Todo cài ứng dụng từ nguồn này rồi xác nhận cập nhật. Bản mới cài đè bản cũ và giữ dữ liệu. APK tạm được xóa khi mở app lần tiếp theo. Tải lỗi được dọn để tránh lưu nhiều tệp APK.

Bản 3.1.2 cần được nâng cấp thủ công một lần lên 3.1.3 để có chức năng này. Thông báo cập nhật xuất hiện khi đang sử dụng app.

## Build

Cài PowerShell 7.4+, JDK 17+ và Android SDK với Platform 36 và Build Tools 36.0.0. Đặt biến ANDROID_HOME trỏ đến SDK. Từ thư mục gốc chạy lệnh sau để tạo target/android/unsigned.apk.

    pwsh -File mobile/android/build.ps1

Để ký trên Windows, chỉ chạy init-signing.ps1 một lần khi tạo ứng dụng mới. Máy phát hành đã có khóa thì bỏ qua bước khởi tạo.

    pwsh -File mobile/android/init-signing.ps1
    pwsh -File mobile/android/build.ps1 -Sign

Khóa nằm trong %LOCALAPPDATA%/TodoApp/AndroidSigning, mật khẩu được bảo vệ bằng Windows DPAPI. Sao lưu an toàn khóa và mật khẩu trong kho bí mật trước khi chuyển máy. Tệp password.xml chỉ dùng được với tài khoản Windows và máy gốc. Các bản nâng cấp phải dùng lại khóa cũ và tăng versionCode trong AndroidManifest.xml.

## Phát hành

Đổi versionName và versionCode, ký APK rồi ghi SHA-256 vào .github/releases/android-vX.Y.Z.md. Đẩy mã nguồn và ghi chú lên main. Tạo một commit riêng từ main bổ sung tệp đã ký mobile/android/TodoApp_X.Y.Z_android.apk và mobile/android/update-tests.apk bằng git add -f rồi gắn tag android-vX.Y.Z cho commit này. Chỉ đẩy tag, giữ tệp APK ngoài lịch sử main. GitHub Actions biên dịch mã nguồn, kiểm tra chữ ký và phiên bản, thử nâng cấp trên Android 15 rồi phát hành với --latest=false để giữ đường dẫn updater Windows.

Với đợt phát hành 3.1.3, build-tests.ps1 tạo APK kiểm thử có cùng khóa ký. Bộ kiểm thử cài bản công khai 3.1.2, tạo dữ liệu trên thiết bị, cài đè 3.1.3 rồi xác minh dữ liệu, cookie và localStorage còn nguyên. Các APK thử nghiệm kiểm tra việc chặn tệp sai khóa ký, hạ phiên bản, mã ứng dụng khác và tệp bị sửa, cùng thông báo và màn hình cài đè của Android. APK thử nghiệm chỉ dùng trên máy ảo và không được đưa vào Assets của bản phát hành.
