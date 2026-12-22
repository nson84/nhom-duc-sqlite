# Chức năng backup

Mục **Bản dữ liệu trống** có một thao tác **Khôi phục về bản trống** trên desktop. Xác nhận tạo bản sao cục bộ **Trước khi khôi phục về bản trống**, dựng SQLite mới rồi chuyển qua Tauri. Sau khi đăng nhập bằng tài khoản mới, bản sao bảo vệ xuất hiện trong danh sách có thời gian tạo và có thể dùng **Dựng DB từ máy này**.

Sau khi dựng DB thử, ứng dụng desktop hiện nút **Dùng dữ liệu này**. Nút yêu cầu Tauri tự dừng backend đang sở hữu, mở DB đã xác minh, kiểm tra tên DB từ `/system/ready` và lưu lựa chọn. Backup mới giữ mật khẩu cũ của ba tài khoản; backup cũ hiện mật khẩu đăng nhập lần đầu khi bootstrap tạo tài khoản thiếu. Nếu không mở được, thử quay lại DB trước. Nút **Quay lại database trước** có trên trang Sao lưu sau khi chuyển. Trình duyệt ngoài desktop chỉ xem kết quả dựng thử.

21/11: màn Sao lưu có hướng dẫn mất máy ngay trên trang: tạo R2 token mới, tìm object `backups/*.ndbak`, dùng Dựng DB thử, đối chiếu rồi chạy launcher bằng hồ sơ đã xác minh. Tệp tải trực tiếp từ Cloudflare Dashboard chưa được nhập từ đường dẫn local vào ứng dụng. Bản nháp trình duyệt không nằm trong backup. Bộ cài mới mang launcher trong `resources` cùng JAR.

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).

### `/sao-luu` — Sao lưu & phục hồi

| | |
|--|--|
| File | `features/backup/BackupsPage.tsx` |
| Ai dùng | **Admin only** |
| API | `/api/v1/backups` |

**Chức năng**
- Cảnh báo khôi phục trực tiếp giải thích rõ nút ghi đè database đang tạm khóa; sao lưu vẫn hoạt động và có thể dựng bản R2 trên database riêng để kiểm tra.
- Hai nút dựng thử được ghi rõ nguồn: **Dựng DB từ R2** cho trường hợp mất máy và **Dựng DB từ máy này** cho tệp local còn trên máy.
- Khi mới mở màn Sao lưu, trạng thái R2 hiển thị đang kiểm tra cho đến khi API trả cấu hình; không báo nhầm là chưa cấu hình trong lúc tải.
- Trạng thái lịch (tần suất, lần kế tiếp, thư mục), cảnh báo lỗi lần gần nhất
- Sao lưu ngay; danh sách bản sao lưu. API khôi phục trực tiếp trả 503; dùng luồng dựng SQLite riêng và chuyển qua desktop sau khi đối chiếu.
- Cấu hình tần suất 1/2/4/8/24 giờ và thư mục. Sau lần sao lưu thành công, ứng dụng giữ 50 bản mới nhất trên máy trong thư mục đang cấu hình. Bản đã dọn có nhãn riêng trong nhật ký.
- Cấu hình bucket/endpoint/khóa R2, kiểm tra kết nối, đồng bộ ngay, xem/tải/kiểm tra bản trên R2. Secret Access Key không được hiển thị lại.
- Màn sao lưu hiển thị giờ tải lên, chính sách một bản mới nhất mỗi ngày trên R2 và giới hạn 50 ngày có sao lưu. Khi máy chủ chưa hỗ trợ, màn hình báo cần cập nhật. Thông báo phân biệt tạo bản trên máy, đã tải lên R2, chưa có bản mới và lỗi đồng bộ.
- Xuất khóa phục hồi để cất ngoài máy, nhập khóa trên máy mới; kiểm tra local/cloud và dựng database khôi phục thử. Database làm việc không bị thay thế; nút restore trực tiếp vẫn khóa.
- Khi dựng SQLite thử, không cần tài khoản database server. Khóa giải mã đã dùng được giữ trong bộ nhớ giao diện tới khi chuyển DB; Tauri lưu khóa phục hồi trong Windows Credential Manager. Hồ sơ JSON không chứa khóa.

## Bổ sung theo code hiện tại

Thao tác sao lưu và phục hồi dành cho Admin.

## Lịch sử rà soát 19/11/2026 (không phải hướng dẫn cấu hình hiện tại)

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.


Bản desktop hỗ trợ Dùng dữ liệu này khi backend dev mặc định đã bật bàn giao. App xác minh backend, giữ đường dẫn ảnh gốc, chờ backend dev sao lưu và nhường cổng rồi tự mở database phục hồi. Quay lại kiểm tra tên database trước khi báo thành công.

Khi đang dùng DB phục hồi, lần dựng tiếp theo vẫn ghi hồ sơ vào `restore-staging` chính để desktop xác minh và chuyển DB.

## Cập nhật audit & SQLite-only 29/11/2026

- Ứng dụng chỉ dùng SQLite cục bộ (`aluminum_app_sqlite`): loại bỏ hoàn toàn ô nhập tài khoản/mật khẩu MySQL, thành phần `MysqlRestoreFields` và hướng dẫn cài MySQL 8 khỏi `BackupsPage.tsx`.
- `prepareLocal(id)` và `prepareCloud(key, recoveryKey)` gọi API dựng tệp SQLite riêng; Tauri `activate_recovery(profilePath, recoveryKey)` chỉ lưu khóa phục hồi trong Windows Credential Manager và tự chuyển/quay lại tệp SQLite mà không ghi đè dữ liệu cũ.
- Hiển thị rõ trạng thái `SQLite cục bộ`, thông báo khi bản sao đã lưu trên máy nhưng đang chờ đồng bộ đám mây và khóa nút chống bấm trùng khi kiểm tra/tải/dựng thử.

Đồng bộ R2 thủ công chờ tối đa 120 giây và báo riêng khi hết thời gian chờ.
