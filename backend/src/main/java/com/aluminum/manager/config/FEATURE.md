# Cấu hình khởi tạo

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

`AdminBootstrap` chỉ tạo tài khoản còn thiếu và giữ nguyên tài khoản đã có. Bản cài mới tạo mật khẩu ngẫu nhiên riêng cho từng tài khoản trong tệp `first-run-credentials-*.txt` dưới `%APPDATA%\AluminumManager`, chỉ chủ máy được đọc. Nếu không ghi được tệp an toàn, bootstrap dừng trước khi tạo tài khoản. Khi chạy qua `scripts/dev-backend.ps1`, mật khẩu thử nghiệm `123456` được cấp qua biến môi trường dev và tài khoản mới đăng nhập được ngay. `ClockConfig` cấu hình thời gian. `SqliteDatabase` cấu hình `SQLiteDataSource` cho profile `sqlite` với khóa ngoại bật, `IMMEDIATE` transaction, collation/hàm thập phân `BigDecimal` (`decimal_text`, `decimal_sum`, `decimal_compare`, `decimal_add`/`subtract`/`multiply`/`divide`/`max`/`min`/`round`) và bộ dịch ngoại lệ `SQLExceptionTranslator` sang `DuplicateKeyException`/`DataIntegrityViolationException`.

`SqliteDatabase` đăng ký collation `customer_name` để tra và kiểm tra trùng tên khách trên mỗi kết nối SQLite.

## Màn hình liên quan

[auth](../../../../../../../../frontend/src/features/auth/FEATURE.md), [system](../../../../../../../../frontend/src/features/system/FEATURE.md)
SQLite đăng ký search_key để tìm tên tiếng Việt theo dạng bỏ dấu.
