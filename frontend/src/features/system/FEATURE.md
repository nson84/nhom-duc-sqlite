# Chức năng system

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).



## Bổ sung theo code hiện tại

Desktop dùng 127.0.0.1:18080 cho cả kiểm tra trạng thái và API. Web gọi /api cùng origin, Vite chuyển tiếp đến backend desktop theo mặc định. Hỗ trợ `VITE_API_BASE_URL` khi triển khai riêng.

Chỉ cho qua ReadyGate khi success=true, status=UP, database=UP và application=aluminum-manager. Dịch vụ khác cùng cổng hoặc response thiếu identity bị từ chối. tests/system-readiness.test.mjs kiểm thử hàm polling thật với Axios và đồng hồ giả; chạy node --test tests/system-readiness.test.mjs, không thêm dependency.

20/11: lưu version/revision/schemaVersion của backend đã xác minh trong bộ nhớ để menu tài khoản hiển thị. Metadata thiếu ghi Không xác định/unversioned, không tự nhận bản mới nhất. Không lưu thông tin xác thực vào metadata này.

Launcher web mặc định chạy ở cổng 15001 và kiểm tra database theo hồ sơ desktop trước khi mở. Khi chỉ định `-DatabasePath` để kiểm thử, cổng web là 15000 và backend là 18081.

Proxy Vite chuyển Origin sang địa chỉ backend desktop khi trình duyệt gửi yêu cầu cùng origin từ 127.0.0.1 hoặc localhost. Các origin khác vẫn được backend kiểm tra.
