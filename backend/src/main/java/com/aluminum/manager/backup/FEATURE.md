# Sao lưu và phục hồi

`POST /api/v1/backups/blank/prepare` yêu cầu Admin xác nhận, tạo và xác minh một bản `.ndbak` bảo vệ cục bộ bằng snapshot đọc SQLite, rồi chạy Flyway trên tệp mới. Kiểm tra toàn vẹn trước khi viết hồ sơ chuyển. SQLite mới chỉ có dữ liệu migration và mục nhật ký của bản sao bảo vệ. Bootstrap desktop tạo tài khoản khi mở lần đầu. Bàn giao giữa các SQLite dùng sao lưu cục bộ để việc chuyển không phụ thuộc R2. Bản trống được dựng theo yêu cầu, ngoài lịch và chính sách lưu trữ `.ndbak`.

Sau khi xác minh bản mới thành công, `BackupService` giữ 50 bản `.ndbak` mới nhất được ghi nhận bởi database hiện tại trong thư mục sao lưu đang cấu hình. Bản vượt giới hạn chỉ bị xóa nếu checksum còn khớp. Nhật ký giữ trạng thái `PRUNED` (V47). Tệp ngoài thư mục, bản SQL cũ và bản trên R2 không nằm trong chính sách này. Lỗi dọn tệp được ghi log và không đổi bản mới thành thất bại.

21/11: launcher `scripts/start-recovered-backend.ps1` được đóng gói cạnh `aluminum-manager.jar` trong tài nguyên Tauri; tự tìm JAR cùng thư mục khi chạy từ bộ cài. Luồng tải R2, xác minh, dựng DB riêng và giữ DB cũ không đổi. Xem `docs/backup-recovery-guide.md` cho các bước trên máy mới.
`R2LatestBackupReadIT` là kiểm thử tùy chọn chỉ đọc object `.ndbak` mới nhất trên R2 thật, so kích thước/checksum rồi giải mã bằng khóa máy đang dùng; không xuất nội dung và không ghi R2.

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

Khi dựng SQLite thử, `BackupSqlPolicy` đọc bảng, cột và giá trị của từng dòng `INSERT` trước khi thực thi. Số thập phân được đọc bằng `BigDecimal`, dữ liệu nhị phân bằng mảng byte và chuỗi được giải mã theo quy tắc của định dạng V2. Số dòng dự kiến được lấy từ các dòng đã kiểm tra để đối chiếu sau khi nhập.

`BackupController`/`BackupService` quản lý sao lưu và lịch; mọi phương thức dưới `/api/v1/backups` chỉ dành cho Admin. Tài khoản chưa đăng nhập nhận 401, Xưởng/Phân phối nhận 403.

Khôi phục qua API hiện tạm trả 503 và không gọi `BackupService.restoreBackup`: cách cũ ghi trực tiếp vào database đang chạy trước khi kiểm thử trên database riêng. Không bật lại trước khi có bước dựng database thử, kiểm tra schema/dữ liệu/ảnh, chuyển đổi có thể quay lại và test khôi phục độc lập. Các file backup hiện có được giữ nguyên.

Bản sao lưu có trạng thái nhận thưởng lễ theo từng nhân viên. Phục hồi bản trước V24 sẽ bỏ các trạng thái thưởng không có trong bản sao lưu.

## Màn hình liên quan

Cấu hình Cloudflare R2 qua `GET/PUT /api/v1/backups/cloud` và thử kết nối qua `POST /api/v1/backups/cloud/test` (Admin). Secret Access Key chỉ nhận khi lưu, mã hóa DPAPI theo tài khoản Windows vào `%APPDATA%/AluminumManager/r2-config.properties` với ACL chủ sở hữu; API chỉ trả endpoint, bucket, Access Key ID và cờ đã cấu hình. Endpoint chỉ chấp nhận S3 API của Cloudflare R2.

Launcher `scripts/dev-web.ps1` dùng backend desktop nên sao lưu, ảnh, khóa phục hồi và cấu hình R2 theo hồ sơ desktop. Chỉ khi truyền `-DatabasePath` để kiểm thử, launcher mới mở backend riêng với hồ sơ `-ProfilePath` hoặc `backend/target/windows-web-r2-profile`.

Bản backup mới là `.ndbak`: SQL V2 và ảnh được nén GZIP, mã hóa AES-256-GCM bằng khóa 256 bit riêng của máy, ghi qua file tạm rồi đổi tên. Khóa lưu DPAPI ở `%APPDATA%/AluminumManager/backup-recovery-key.bin`; Admin phải xuất khóa và cất ngoài PC. Máy mới có thể nhập lại khóa, không ghi đè khóa đã tồn tại. Backup cũ `.sql` không tự tải lên cloud.

Sau khi backup thành công, tác vụ nền thử tải `.ndbak` cùng manifest lên R2; lịch thử lại mỗi 5 phút. Mỗi lần đồng bộ kiểm tra checksum local, giải mã thử, và HEAD object sau upload. Danh sách object R2 độc lập với `backup_logs`. Admin có thể đồng bộ, tải xuống, kiểm tra giải mã, và dựng database thử bằng Flyway. Database thử có tên `aluminum_restore_*`; ảnh được viết vào thư mục staging riêng. Không ghi đè database đang làm việc. Desktop hỗ trợ chuyển sang database staging đã xác minh và quay lại database trước; API restore trực tiếp tiếp tục trả 503.

R2 giữ một bản mới nhất cho mỗi ngày theo giờ Việt Nam, tối đa 50 ngày có bản sao. Dùng thời điểm tạo trong tên tệp của ứng dụng, kể cả khi mất mạng và tải bù sau. `CloudBackupService` tính chung bản trên máy và R2 trước khi chọn bản chờ tải. Khi cập nhật cùng ngày, tải bản mới bằng tên riêng rồi kiểm tra kích thước, metadata SHA-256 và manifest của các bản cần giữ trước khi xóa bản cũ và manifest tương ứng. Quy tắc này cũng áp dụng cho ngày cũ có nhiều bản. Lỗi tải hoặc xác minh sẽ ngăn dọn, lỗi xóa sẽ được thử lại. Dữ liệu ngoài mẫu tên quản lý được giữ nguyên. Trên máy vẫn giữ 50 bản gần nhất.

Dựng SQLite thử không yêu cầu tài khoản database server. `scripts/restore.ps1` chỉ gọi `POST /api/v1/backups/{id}/prepare` sau khi đăng nhập Admin, trả hồ sơ staging đã xác minh và không kích hoạt hay ghi đè dữ liệu đang dùng.

Sau khi mở desktop khoảng 30 giây, desktop yêu cầu một bản `startup` kể cả khi backend đã chạy sẵn. Khi đóng bình thường, desktop yêu cầu bản `shutdown`: nếu sở hữu backend thì dùng stdin rồi dừng Java; nếu dùng backend có sẵn thì dùng API loopback và giữ backend đó chạy. Sau bản `shutdown` thành công, backend đợi thử đồng bộ R2 trước khi trả lời/thoát; lỗi mạng vẫn giữ bản local và được thử lại khi backend chạy lần sau. API yêu cầu mã ngẫu nhiên trong tệp chỉ chủ Windows đọc được, đổi mỗi lần backend khởi động; không nhận truy cập từ mạng ngoài. Backend cũ không có API này cần được khởi động lại bằng bản mới. Tick đầu riêng của backend (trễ khoảng 30 giây) vẫn tạo backup nếu bản gần nhất đã cách ít nhất 5 phút; các tick sau theo lịch 1/2/4/8/24 giờ. Bản thành công được thử đồng bộ lên R2; lỗi mạng được thử lại mỗi 5 phút khi backend còn chạy. Lịch tắt ở chế độ diễn tập phục hồi tắt backup tự động. Tạo backup V2 đã xuất SQL và ảnh theo luồng; giải mã và dựng SQLite thử vẫn giữ nội dung trong RAM trong giới hạn hiện có.

[backup](../../../../../../../../frontend/src/features/backup/FEATURE.md)

## Lịch sử rà soát 19–21/11/2026 (các mô tả MySQL và giới hạn cũ chỉ là lịch sử; xem cập nhật SQLite-only bên dưới)

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.

Tệp khóa/cấu hình dùng ACL chỉ chủ sở hữu trên Windows và quyền POSIX 0600 trên Linux; filesystem không hỗ trợ cả hai bị từ chối. Có test kiểm tra quyền thực tế trên từng nền tảng.

Rà soát 19/11: quyền POSIX tệp0600/thư mục0700; staging kiểm tra khóa ngoại thực tế sau import, vì SET FOREIGN_KEY_CHECKS=1 không kiểm tra lại dòng cũ. SQL dump giới hạn 32 Mi ký tự và kiểm tra dung lượng ảnh trước đọc; vẫn dùng RAM, chưa streaming đầy đủ. Test giới hạn bộ đệm và staging SQL/ảnh/FK. Restore production vẫn khóa.

Audit tại HEAD b290e3c: bộ tạo dump giữ cột DEFAULT_GENERATED (đặc biệt created_at/updated_at), chỉ bỏ cột tính toán STORED/VIRTUAL GENERATED. Staging đối chiếu mọi đường dẫn product-image trong bảng products với ảnh đã xác minh và dựng ở thư mục staging; thiếu ảnh phải trả lỗi. BackupBusinessMysqlIT bảo vệ dữ liệu hai sổ, quan hệ dòng hàng/thanh toán/nhân sự, ảnh và thời điểm lịch sử bằng database thử riêng.

Tại audit b290, phục hồi có tác giả vẫn NOT_VERIFIED. Giới hạn này được xử lý cho backup mới bởi V44 bên dưới; backup cũ thiếu tác giả vẫn không thể tự bổ sung.

Audit b361221: mở rộng test public createManualBackup/verifiedArchive, SHA256, PNG,26 bảng bao gồm cặp nội bộ, phế liệu, raw layers và snapshot tháng/năm. Liệt kê thêm FK local của attendance_day_locks và customer_leads; không tự sửa liên kết hoặc khôi phục tài khoản. Test máy mới có tài khoản khác cùngID vẫn bị từ chối thay vì gán nhầm tác giả. Workload gần32Mi ký tự khôi phục đủ, vượt giới hạn báo FAILED và giữ bản cũ, không gọi upload file lỗi. Dump vẫn dùng RAM; số đo và giới hạn tại docs/audit-next-main.md.

20/11: V44 giữ các tác giả được tham chiếu bằng bản ghi không đăng nhập được (__historical_ID, tên gốc ở historical_username, mật khẩu sentinel, inactive bắt buộc bởi CHECK). Bản backup mới xuất riêng ba tài khoản vận hành `admin`, `phanphoi`, `xuong` cùng hash mật khẩu, vai trò và trạng thái vào archive đã mã hóa để phục hồi vẫn đăng nhập bằng mật khẩu cũ; không xuất phiên. Các tác giả khác vẫn bị khóa. Database cũ không bị thay đổi vì luôn dựng DB riêng. Bản backup cũ không có hash thì tài khoản được bootstrap mật khẩu lần đầu.

Sau xác minh staging, trả thêm profilePath và ghi hồ sơ JSON chỉ chủ máy đọc, không chứa thông tin xác thực MySQL. Tauri mới có thể chuyển sang DB này bằng nút, giữ DB trước để quay lại; launcher start-recovered-backend.ps1 vẫn là công cụ cũ. Backend phục hồi chạy với APPDATA/credentials riêng, lịch sao lưu local bật khi người dùng chọn vận hành. Khóa giải mã đã dùng để dựng bản sao được chuyển an toàn sang runtime mới; cấu hình R2 đã nhập trên máy được sao chép sang runtime này và cần kiểm tra kết nối. Không bật restore trực tiếp. Hướng dẫn: docs/recovery-runbook.md.

BackupSqlPolicy giới hạn câu lệnh staging vào SET FOREIGN_KEY_CHECKS, DELETE và INSERT chỉ có literal đúng định dạng dump. Không cho USE, DDL, bảng có schema, hàm/biểu thức hoặc nhiều câu lệnh. Kiểm tra trước khi tạo DB; import dùng MySQL backslash escaping theo writer kể cả khi server bật NO_BACKSLASH_ESCAPES. Không thay định dạng V2 hoặc thực thi SQL tự do từ archive.

R2LiveRecoveryIT là test opt-in riêng với ALUMINUM_TEST_R2_CONFIG_FILE trỏ cấu hình DPAPI có sẵn và SQLite thử trong thư mục tạm. Không chạy trong CI thường. Chỉ thử fixture AES riêng dưới verification/UUID, kiểm tra PUT/HEAD/GET, so byte, giải mã/dựng DB rồi xóa chính object mới tạo. Cấu hình R2 không đổi; không dùng dữ liệu/khóa giải mã backup nghiệp vụ. Đã chạy đạt trong lượt20/11.


Backend local chạy bằng dev-backend.ps1 với cấu hình SQLite mặc định có thể bàn giao cho desktop. dev-handoff-check trả đường dẫn ảnh sau xác thực loopback và token; dev-handoff chỉ dừng JVM sau khi sao lưu thành công.

`StagedRestoreService` dùng `ALUMINUM_RESTORE_STAGING_DIR` (hoặc cấu hình `aluminum.restore.staging-dir`) do desktop hoặc launcher truyền để ghi hồ sơ và ảnh vào thư mục dựng DB chính, kể cả khi backend có runtime riêng.

SQLite-only: `BackupService` xuất `.ndbak` V2 từ SQLite giữ đúng số thập phân `DECIMAL_TEXT`, `StagedRestoreService` dựng DB thử SQLite riêng qua Flyway `db/sqlite` và `SqliteArchiveImport` (xác minh khóa ngoại và `PRAGMA integrity_check`), còn `DesktopBackupControl`/`RecoveryKeyService`/`R2CloudService` hỗ trợ ghi đè đường dẫn tệp cục bộ cho môi trường kiểm thử tách biệt.

## Cập nhật audit SQLite 29/11/2026

- **Streaming & RAM**: `BackupService` xuất SQL và ảnh Base64 theo luồng trực tiếp qua `EncryptedBackupCodec.encryptStream` (tính SHA-256 trên đường ghi, không tạo bản sao `StringBuilder` + `byte[]` + `Files.readAllBytes`), và dùng giao dịch đọc `BEGIN DEFERRED` trên SQLite thay vì khóa ghi `IMMEDIATE`. `verifiedArchive` và `pruneLocalBackups` tính SHA-256 theo luồng.
- **Độ an toàn dựng thử & chống trùng tên**: `StagedRestoreService.prepare` tự dọn thư mục staging mới tạo khi dựng thử thất bại giữa chừng (không đụng DB đang chạy hay bản dựng đã xác minh trước đó); `BackupService` tự tăng mốc mili-giây nếu trùng tên tệp `.ndbak` trong các lần sao lưu liên tiếp.
- **Kiểm thử đa nền tảng**: giữ nguyên Windows DPAPI cho production, bổ sung `TestSecretProtectorConfiguration` (AES-256-GCM trong test scope cho Linux CI), `WindowsSecretProtectorTest` chạy DPAPI thật trên Windows runner, và tắt `DesktopShutdownBackup` stdin listener trong test scope (`aluminum.desktop-backup.stdin-shutdown-enabled=false`) để loại bỏ cảnh báo treo JVM Surefire 30 giây.

## Cập nhật SQLite-only 29/11/2026

- Loại bỏ hoàn toàn nhánh sao lưu/dựng thử MySQL và yêu cầu tài khoản MySQL ở `BackupService`, `StagedRestoreService`, `BackupController` (`POST /{id}/prepare` không cần body, `POST /cloud/prepare` chỉ nhận `key` + `recoveryKey`).
- Giữ nguyên định dạng `.ndbak` V2 (`-- ALUMINUM_MANAGER_BACKUP_V2`, `SET FOREIGN_KEY_CHECKS`, `BackupSqlPolicy`, `SqliteArchiveImport`, escape chuỗi V2) để các bản sao lưu lịch sử trước đây vẫn giải mã và khôi phục an toàn vào SQLite.
- Toàn bộ kịch bản từ `BackupBusinessMysqlIT`, `BackupCapacityMysqlIT`, `StagedRestoreMysqlIT` đã chuyển sang `BackupBusinessSqliteTest`, `BackupCapacitySqliteTest` và `StagedRestoreServiceTest` chạy mặc định cùng `mvnw test`; `R2LiveRecoveryIT` dựng thử sang SQLite `@TempDir`.

- Kiểm tra bản trên R2 (`CloudBackupService.verify`) giải mã và xác nhận marker đầu/cuối V2 bằng bộ đệm cố định, không giữ toàn bộ SQL/ảnh giải nén. Luồng dựng SQLite staging vẫn có giới hạn RAM riêng; không thay đổi định dạng archive hoặc thuật toán mã hóa.

Mã sản phẩm trong danh mục dùng dạng SP-0001. Khi nâng cấp hoặc dựng lại từ bản sao lưu cũ, hệ thống đổi mã cũ và mã tham chiếu trên dòng phiếu theo cùng bảng ánh xạ.
