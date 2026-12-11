# Nguyên tắc làm việc với dự án

Trước khi sửa code, tìm và đọc `FEATURE.md` trong từng thư mục frontend/backend liên quan, [docs/feature.md](docs/feature.md) để xác định các module liên quan và [docs/requirements.md](docs/requirements.md) để nắm quy tắc chung. Khi thay đổi liên quan quyền, dữ liệu, API hoặc giao diện dùng chung, đọc thêm các module `security`, `shop`, `common` và tài liệu tương ứng nếu có liên quan.

Sau mỗi thay đổi code, đối chiếu lại hành vi thực tế và cập nhật `FEATURE.md` của các thư mục bị ảnh hưởng trong cùng thay đổi; cập nhật `docs/requirements.md`, `docs/api-specification.md`, `docs/database-erd.md`, `docs/test-plan.md` và `README.md` khi quy tắc, API, dữ liệu, kiểm thử hoặc cách chạy tương ứng thay đổi. Nếu hành vi không đổi, kiểm tra và giữ tài liệu chính xác. Khi thêm/xóa màn hình, module hoặc route, tạo/cập nhật tài liệu trong thư mục và mục lục `docs/feature.md`.

Tài liệu ghi hành vi đã triển khai, quyền, giới hạn và liên kết code liên quan; phân biệt rõ phần dự kiến hoặc chưa hỗ trợ. Không khẳng định chức năng hoạt động chỉ vì có trong tài liệu: đối chiếu code và kiểm thử phù hợp. Không xóa dữ liệu hoặc thay đổi của người dùng khi cập nhật tài liệu.

Khi tạo hoặc sửa form, modal hay hàng nhập liệu trong frontend, áp dụng [quy tắc căn hàng và khoảng cách trong form](.cursor/rules/ui-form-spacing.mdc). Các nhãn và ô nhập trong cùng hàng phải thẳng hàng, kể cả khi nhãn dài hoặc có lỗi kiểm tra dữ liệu.

## Kiểm thử và đồng bộ mã nguồn

- Sau mỗi chức năng hoạt động đúng và kiểm thử liên quan đã đạt, chủ động tạo commit riêng cho thay đổi của chức năng rồi push bình thường lên `origin/main`, trừ khi người dùng chỉ định nhánh khác. Nếu kiểm thử chưa đạt, tiếp tục xử lý và kiểm thử lại trước khi đẩy chức năng.
- Trước khi commit, xem diff và danh sách tệp staged. Giữ lại các thay đổi ngoài phạm vi và chỉ đưa mã nguồn, kiểm thử, cấu hình mẫu và tài liệu phù hợp lên Git.
- Sau khi push, dùng `git ls-remote` đọc mã commit của nhánh trực tiếp từ máy chủ rồi đối chiếu với `git rev-parse HEAD` và `git status --short`. Chỉ báo đồng bộ toàn bộ khi hai mã trùng nhau và thư mục làm việc sạch. Nếu có thay đổi còn lại hoặc không xác minh được, báo rõ. Không force-push hoặc reset để làm khớp.

## Bảo vệ dữ liệu

- Kiểm thử bằng cơ sở dữ liệu riêng. Giữ cơ sở dữ liệu đang sử dụng, ảnh nghiệp vụ, bản sao lưu, khóa phục hồi, thông tin đăng nhập và cấu hình bí mật ngoài commit.
- Trước thao tác có thể thay đổi hoặc thay thế dữ liệu đang sử dụng, xác minh đúng cơ sở dữ liệu đích, tạo và kiểm tra bản sao lưu có thể phục hồi, rồi thử thao tác trên bản sao trước. Xác nhận với người dùng trước khi xóa dữ liệu hoặc ghi đè dữ liệu đang sử dụng.
