# Phục hồi không ghi đè database cũ

Dùng ứng dụng phiên bản SQLite (schema V48 trở lên). Cất riêng tệp `.ndbak` và khóa phục hồi. Khóa giải mã khác mật khẩu đăng nhập. Máy đích chỉ cần Java 17 và bộ cài ứng dụng (SQLite được nhúng sẵn). Không gửi khóa hoặc mật khẩu lên Git hay chat.

## Dựng và kiểm tra

1. Admin → Sao lưu → chọn bản local/R2 → Dựng cơ sở dữ liệu thử. Máy mới nhập khóa phục hồi cũ khi cần.
2. Chờ kết quả cố định: tên `aluminum_restore_*`, tệp SQLite riêng, thư mục ảnh và `verified-recovery.json`. Hồ sơ chỉ sinh sau kiểm tra số dòng, khóa ngoại (`PRAGMA foreign_key_check`), `PRAGMA integrity_check` và ảnh.
3. Đối chiếu phiếu, kg từng loại, từng lần thu/chi, công nợ, lương/ứng và bản chốt. Backup mới giữ ba tài khoản vận hành và hash mật khẩu trong archive mã hóa; các tác giả khác inactive. Backup cũ thiếu tác giả có thể bị từ chối; tạo bản mới từ nguồn còn chạy được, không NULL hoặc bỏ FK.

## Dùng dữ liệu đã dựng trong ứng dụng desktop

1. Trong khối kết quả dựng thử, bấm **Dùng dữ liệu này**. Ứng dụng sẽ sao lưu và dừng backend do nó khởi động, mở DB đã dựng và kiểm tra tên DB từ `/system/ready`. Nếu backend dev được khởi động bằng dev-backend.ps1 với cấu hình mặc định và đã bật bàn giao, desktop có thể sao lưu và yêu cầu nhường cổng. Backend ngoài khác bị từ chối.
2. Nếu chuyển thành công với backup mới, đăng nhập bằng mật khẩu cũ. Với backup cũ thiếu tài khoản, giao diện hiện mật khẩu lần đầu của tài khoản được tạo; cất mật khẩu, đăng nhập rồi đổi mật khẩu.
3. Đối chiếu dữ liệu trong ứng dụng. Backend của DB phục hồi có thư mục ảnh và khóa JWT riêng. Nó dùng lại khóa giải mã và sao chép cấu hình R2 đã nhập trên máy này vào runtime mới; bản sao local tự động tiếp tục chạy. Mở **Khóa phục hồi** để kiểm tra và cất khóa ngoài máy, rồi bấm **Kiểm tra kết nối** và xem bản mới có đồng bộ R2 hay không.

Tauri giữ lựa chọn cơ sở dữ liệu SQLite và khóa phục hồi trong Windows Credential Manager để lần mở sau tự kết nối. Hồ sơ xác minh không chứa khóa. Tệp SQLite cũ vẫn tồn tại nguyên vẹn. Khi backend mới không mở được, desktop thử mở lại backend cũ và báo lỗi. Nếu việc mở lại cũng thất bại, không tự xóa tệp dữ liệu nào; xem `backend.log`.

## Quay lại

Vào **Sao lưu → Quay lại cơ sở dữ liệu trước**. Ứng dụng sao lưu trạng thái hiện tại, chuyển về tệp SQLite trước, kiểm tra tên cơ sở dữ liệu rồi yêu cầu đăng nhập lại. Dữ liệu đã ghi trên bản phục hồi không tự nhập gộp vào dữ liệu cũ. Không xóa tệp dữ liệu nào trước khi đối chiếu.

Launcher `scripts/start-recovered-backend.ps1` dùng cho kiểm tra kỹ thuật của hồ sơ SQLite (`verified-recovery.json`), truyền `ALUMINUM_SQLITE_PATH` cô lập và khôi phục biến môi trường của cửa sổ gọi sau khi thoát. Luồng desktop tự khởi động backend trực tiếp.

Restore trực tiếp DB đang chạy tiếp tục khóa. Diễn tập cùng máy không thay thế kiểm thử R2, bộ cài và máy vật lý khác.


Bản desktop có thể bàn giao backend dev mặc định khi dùng bản build mới của cả backend và desktop. [Quy trình chuyển dữ liệu](recovery-runbook.md).

### Dựng thử bản local bằng script

Chạy `scripts/restore.ps1` với `-BackupId` và mật khẩu Admin. Script gọi API `/backups/{id}/prepare` không cần body, trả `profilePath` và tên SQLite staging; không chuyển database đang hoạt động. Đối chiếu dữ liệu trước khi chuyển bằng luồng desktop hoặc kiểm tra kỹ thuật với launcher ở trên. Không đưa mật khẩu thật vào tài liệu hoặc lịch sử lệnh dùng chung.
