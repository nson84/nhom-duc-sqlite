# Thành phần dùng chung

`APPLICATION_STARTING` trả HTTP 503 khi endpoint readiness được gọi ngay trong lúc khởi tạo.

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

`ApiResponse`, `BusinessException`, `ErrorCode`, `GlobalExceptionHandler`, `NameValidation`, `SqlDialect` quy định phản hồi, kiểm tra chung và tương thích SQL giữa MySQL và profile `sqlite` (chuẩn hóa `DATE`/`DATETIME`, bỏ khóa hàng `FOR UPDATE`/`FOR SHARE`, đọc khóa ngoại `Long` an toàn và làm tròn theo scale của `DECIMAL_TEXT`). Không có màn hình riêng.

## Màn hình liên quan

Không có màn hình riêng.
