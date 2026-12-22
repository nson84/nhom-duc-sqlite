# Kiểm thử đã khóa và phần còn lại

## Tổng quan chuyển nội bộ và khôi phục dữ liệu trống

- `DashboardInternalTransferTest` dùng SQLite tạm để đối chiếu mua ngoài, phiếu nháp/hủy, phiếu xuất và nhận liên kết, nhiều giao dịch, số âm và ranh giới tháng/năm theo ngày lập phiếu.
- `BackupControllerTest`, `SqliteBackupRestoreAuditTest` và `StagedRestoreServiceTest` kiểm tra xác nhận, lỗi tạo bản sao bảo vệ, bản cũ, snapshot WAL, SQLite mới từ Flyway và phục hồi bản sao bảo vệ.

## Refactor dự án sang SQLite duy nhất (29/11/2026 — nhánh `refactor/sqlite-only`)

- **Loại bỏ hoàn toàn MySQL runtime/config/CI**: gỡ `mysql-connector-j` và `flyway-mysql` khỏi `backend/pom.xml`, gộp cấu hình SQLite duy nhất vào `application.yml`, xóa `application-sqlite.yml` và `db/migration/`, đơn giản hóa `SqlDialect` cùng toàn bộ service, `StagedRestoreService`, `BackupController`, Tauri Rust (`backend.rs`, `credentials.rs`), `BackupsPage.tsx`, scripts và `.github/workflows/verify.yml` / `windows-installer-smoke.yml`.
- **Chuyển đổi toàn bộ `*MysqlIT` sang kiểm thử SQLite chạy mặc định**:
  - `StockLifecycleMysqlIT` → `StockLifecycleSqliteTest` (45 ca nghiệp vụ kho, thu nợ đợt, kiểm kê, chốt tháng/năm, chuyển nội bộ, công thợ Xưởng, đồng thời & khóa kỳ trên `@TempDir` SQLite).
  - `BackupBusinessMysqlIT` → `BackupBusinessSqliteTest` (round-trip đầy đủ 2 sổ, ảnh, timestamp lịch sử, tác giả lịch sử inactive, cách ly máy mới).
  - `BackupCapacityMysqlIT` → `BackupCapacitySqliteTest` (sao lưu sát ngưỡng 32 MiB và vượt ngưỡng giữ nguyên bản hợp lệ trước đó).
  - `StagedRestoreMysqlIT` → gộp vào `StagedRestoreServiceTest` (từ chối FK hỏng, giải mã chuỗi escape lịch sử V2 + ảnh vào SQLite).
  - `PayrollMigrationMysqlIT` + `ProductionCopyUpgradeIT` → `SqliteMigrationUpgradeTest` (kiểm tra ràng buộc `chk_payroll_total` và nâng cấp Flyway SQLite `V48 → V51` bảo toàn hash từng dòng + idempotent).
  - `R2LiveRecoveryIT` chuyển sang dựng thử trên SQLite `@TempDir` (opt-in qua `ALUMINUM_TEST_R2_CONFIG_FILE` trên Windows).
- **Script & Desktop**: `scripts/test-windows-build.ps1`, `scripts/test-recovered-backend.ps1` (SQLite profile isolation), `cargo check --offline` + `cargo test --offline` (5/5 đạt), `node --test tests/*.test.mjs` (16/16 đạt) và `npm run build` đạt.
- **Hạng mục `NOT_VERIFIED` tại môi trường sandbox**: `R2CloudServiceTest.configurationFileIsPrivateToOwner` (hạn chế Windows AppContainer ACL trên `%TEMP%`), `R2LiveRecoveryIT` / `R2LatestBackupReadIT` (cần cấu hình R2 thật), cài đặt/nâng cấp/gỡ bỏ NSIS trên Windows sạch.

## Audit & ổn định hóa SQLite (29/11/2026 — nhánh `audit/sqlite-stabilization`)

- **Phase 1 (Linux CI & Surefire hang)**: `WindowsSecretProtectorTest` (DPAPI thật trên Windows + AES-256-GCM test scope), `TestSecretProtectorConfiguration` dùng trên Linux CI, tắt `DesktopShutdownBackup` stdin reader trong test scope (`aluminum.desktop-backup.stdin-shutdown-enabled=false`) loại bỏ cảnh báo Surefire 30s JVM kill.
- **Phase 2 (Kỳ công tháng bị chia)**: `FactorySplitMonthPayrollTest` xác minh tháng 02/2026 chia giữa Kỳ A (`01/01–14/02`) và Kỳ B (`15/02–31/05`) không cắt mất chấm công/tăng ca nửa đầu tháng, khóa đúng phạm vi khi mở lại kỳ công, không chặn chốt sổ tháng nửa đầu Kỳ A.
- **Phase 3 (Độ chính xác thập phân SQLite)**: `SqliteDecimalAccuracyTest` xác minh `salesByProduct` sắp xếp theo số (`COLLATE decimal_text`), số nhỏ `0.001 kg`, số tiền lớn `90.000.000.000,1000`, cộng nhiều dòng thập phân, quy đổi `kg`/`tạ`/`tấn`, thu/trả nợ nhiều đợt, nợ chuyển kỳ, chuyển nội bộ, hủy/đảo phiếu (và sửa `preCountQuantity` loại phiếu đảo), lương/tăng ca/ứng/phụ cấp, giá nhập nhiều lần cùng ngày.
- **Phase 4 (Khóa kỳ & sửa/hủy phiếu)**: `SqlitePeriodLocksMatrixTest` kiểm tra toàn bộ ma trận tháng mở, tháng khóa, chốt sổ tháng tùy chọn (`voidTransaction` chặn hủy trong tháng đã chốt sổ tháng), mở lại tháng, chốt năm, thu nợ chuyển kỳ qua khóa tháng và hai kỳ chia chung một tháng dương lịch.
- **Phase 5 & 8 (Sao lưu, dựng thử & retention)**: `SqliteBackupRestoreAuditTest` và `BackupRetentionAuditTest` xác minh round-trip SQLite → SQLite, fixture MySQL cũ → SQLite, chuỗi tiếng Việt có dấu nháy đơn/ký tự đặc biệt, ảnh PNG, checksum hỏng, khóa sai, tự dọn staging lỗi giữa chừng không đụng DB đang chạy hay staging đã xác minh, giữ 50 bản local (`PRUNED`), giữ nguyên file ngoài thư mục/file `.sql`/file lệch checksum và giữ bản local khi R2 lỗi mạng.
- **Phase 6 (Hiệu năng & RAM)**: `SqlitePerformanceBenchmarkTest` đo 201 phiếu kho trước/sau streaming backup + `BEGIN DEFERRED`: thời gian sao lưu giảm từ `205 ms → 87 ms`, xác minh `9 ms → 5 ms`, dựng thử `516 ms → 291 ms`, biến động heap khi sao lưu giảm từ `11.397 KB → 4.817 KB`.
- **Phase 7 (Giao dịch, đồng thời & idempotency)**: `SqliteConcurrencyAndIdempotencyTest` xác minh bán vượt tồn đồng thời, xác nhận trùng, thanh toán trùng `idempotency_key`, sao lưu song song ghi phiếu, chốt tháng song song tạo nháp, rollback lỗi giữa chừng và ánh xạ `CannotAcquireLockException` → HTTP `503 DATABASE_BUSY`.
- **Phase 9 (Bảo mật)**: `SqliteSecurityAuditTest` kiểm tra phân quyền Admin/Phân phối/Xưởng, chặn giả mạo `X-Shop-Code`/`scope=all`, không lộ R2 secret, `Cache-Control: no-store` cho khóa phục hồi, chặn path traversal `ProductImages`, bảo toàn mã HTTP của `ResponseStatusException`.
- **Phase 10 (Giao diện)**: `frontend/tests/error-and-sqlite-ui.test.mjs` + `npm run build` (`tsc --noEmit && vite build`).
- **Hạng mục `NOT_VERIFIED` tại môi trường hiện tại**: `*MysqlIT` (không có MySQL 8 trong môi trường này), `R2LiveRecoveryIT` / R2 thật (không có cấu hình R2 thật trong sandbox), kiểm thử cài đặt/gỡ bỏ NSIS và chuyển DB trực tiếp trên Windows sạch.

## Kỳ làm việc giao nhau trong một tháng

Ca hồi quy SQLite V50 chặn hai kỳ mở chồng ngày dù mã kỳ không liên tiếp, cho mở và khóa riêng hai phần của cùng tháng, đối chiếu phiếu ngay hai phía nửa đêm, nợ đầu kỳ 90 / thu trong kỳ 20 / còn cuối kỳ 70, và tồn đầu kỳ 10.123456 kg. Lịch sử có 501 dòng mới hơn vẫn phải tìm được dòng thuộc tháng cũ. Diễn tập nâng cấp V49 lên V50 giữ nguyên thời gian mở, khóa và nội dung bản chốt tháng cũ.

## Tiêu chí nghiệm thu chuyển từ MySQL V48 sang SQLite

Ca hồi quy sau rà soát kiểm tra giá trị phân bổ 200 kg từ phiếu 300 kg trị giá 100.000 đồng phải là `66666.6667`, tra và từ chối khách trùng khi đổi hoa thường, nâng cấp V48 lên V49 giữ nguyên các hồ sơ xung đột, và launcher MySQL khởi động với đúng profile dù cửa sổ gọi đang chọn SQLite.

Bản V49 đạt 133 ca backend, gồm 4 ca tích hợp kiểm thử khôi phục trên MySQL cục bộ tách biệt và nhập bản sao MySQL vào SQLite. Script kiểm tra launcher đạt với Java mô phỏng. Chưa đóng gói hoặc kiểm tra phục hồi R2 trên Windows sạch trong lượt này.

Repo thử dùng SQLite mặc định. Các ca dưới đây dùng để đối chiếu bản chuyển đổi với MySQL trên bản sao dữ liệu riêng.

Mốc đối chiếu ngày 28/11/2026 đạt 110 unit test backend, 56 ca tích hợp trên MySQL thử nghiệm riêng và 11 ca frontend.

Cập nhật ngày 28/11/2026 (hoàn thiện tương thích và bật mặc định profile `sqlite` theo yêu cầu đóng gói app desktop): toàn bộ service/controller dùng JDBC và JPA (`SqlDialect`, `SqliteDatabase` với `SQLExceptionTranslator`, `CatalogService`, `CustomerService`, `StockDocumentService`, `DocumentSequenceService`, `StockController`, `DashboardService`, `YearEndBalanceService`, `MonthlyBookController`, `MonthlyInventoryValuation`, `InventoryCarryoverService`, `FactoryService`, `FinanceService`, `AnnualBookService`, `AttendanceService`, `JwtService`, `BackupService`, `StagedRestoreService`) đã tương thích profile `sqlite`; `application.yml` đặt `spring.profiles.default: sqlite` và `frontend/src-tauri/src/backend.rs` bật SQLite mặc định (có thể quay lại MySQL bằng `ALUMINUM_DESKTOP_SQLITE=0` / `SPRING_PROFILES_ACTIVE=mysql`).
- `SqliteSpringContextTest` (2 ca): khởi động full `@SpringBootTest` với `@ActiveProfiles("sqlite")`, Flyway `db/sqlite` đến V68, Hibernate `SQLiteDialect`, `AdminBootstrap`, `AuthService` (đăng nhập/đổi mật khẩu/đăng xuất), `JwtService` (thu hồi phiên), `SettingsService` và `SystemController.ready()` (`UP`, schema `68`, engine `sqlite`).
- `SqliteBusinessLifecycleTest` (4 ca): chạy luồng nghiệp vụ đầu–cuối trên SQLite tách biệt cho cả Xưởng (tài khoản QR, kỳ/tháng, danh mục, khách mua + kiểm tra dịch lỗi trùng `DuplicateKeyException`, nhập/bán, đối chiếu giá vốn tham chiếu, bán/hủy phế liệu, chấm công/tăng ca giờ & buổi/thưởng lễ `ON CONFLICT (idempotency_key)`/kỳ lương/ứng lương/chi lương/điểm danh, chốt tháng/năm Xưởng, `yearReport`/`customerYear`/`settlement` với `GROUP_CONCAT`, sổ năm, chuyển kỳ) và Phân phối (đồng bộ danh mục, nháp/hủy/thùng rác, nhập/bán theo tấn, sửa phiếu trong 24 giờ, chốt sổ tháng `reconcile`, thu nợ theo đợt + retry + hoàn tác rollback khi lỗi và khi xuất vượt tồn, thu chi, kiểm kê hao hụt, chốt năm/mở lại chốt năm/chốt lại với định giá LIFO và lãi chính xác, các báo cáo tài chính, chuyển kho nội bộ Phân phối → Xưởng và đảo cặp); sao lưu mã hóa `.ndbak` → dựng thử SQLite bằng `StagedRestoreService`/`SqliteArchiveImport` (kiểm tra khóa ngoại, `PRAGMA integrity_check`, chuỗi tiếng Việt có dấu nháy đơn và số thập phân chính xác); và kiểm thử độc lập các hàm thập phân `DECIMAL_TEXT` 19 chữ số (`100000000000000.0001`), tổng hợp nhiều nhóm `GROUP BY` và hàm cửa sổ `OVER`.
- Bộ kiểm thử backend `mvnw.cmd test` (loại trừ `R2CloudServiceTest` do hạn chế ACL của Windows AppContainer sandbox; các `*MysqlIT`/`R2*IT` opt-in bỏ qua khi không có biến môi trường MySQL/R2): 183 ca tổng cộng (124 ca thực thi đạt, 59 ca opt-in skipped), 0 lỗi, 0 thất bại.
- Phần còn lại trước khi đổi profile mặc định sang SQLite: chạy đối chiếu song song trên bản sao dữ liệu MySQL V48 thật (như mục tiêu phía dưới), xác minh `R2CloudServiceTest` trên Windows ngoài sandbox và diễn tập chuyển máy / khôi phục SQLite kèm ảnh qua R2 trên ứng dụng desktop Windows sạch.

- **Đối chiếu dữ liệu nguồn và đích.** Cố định một ảnh chụp nguồn V48, nhập vào SQLite trống rồi so sánh theo khóa chính từng dòng và số dòng từng bảng. Đối chiếu khóa ngoại, khóa duy nhất, giá trị `NULL`, tiếng Việt, ngày giờ nghiệp vụ, mã phiếu, ID và liên kết giữa hai vế phiếu nội bộ. Kiểm tra tài khoản, vai trò và tác giả lịch sử; báo chênh lệch theo bảng và khóa, tránh ghi mật khẩu băm hoặc khóa giải mã vào log. Đối chiếu checksum từng ảnh.
- **So sánh số thập phân chính xác.** So sánh bằng số thập phân theo độ chính xác và quy tắc làm tròn của nghiệp vụ, với sai số cho phép bằng 0. Kiểm tra cả lưu/đọc và phép cộng, nhân, chia, tổng hợp, phân bổ và làm tròn. Bao phủ các mức nhỏ nhất của từng cột, số lớn sát giới hạn, giá trị âm hợp lệ và giao dịch lặp nhiều lần. Ca hồi quy cụ thể: giá trị `100000000000000.0001` hợp lệ với MySQL `DECIMAL(19,4)` bị SQLite lưu thành `100000000000000` khi dùng trực tiếp cùng khai báo cột. Một số nguyên 64 bit có hệ số cố định cũng chỉ chứa được tối đa `9223372036854775807` đơn vị nhỏ nhất, trong khi `DECIMAL(19,4)` có thể chứa `9999999999999999999` đơn vị nhỏ nhất.
- **Chạy cùng kịch bản trên hai engine.** Trên bản sao cùng dữ liệu, đối chiếu phản hồi và trạng thái sau từng thao tác nhập, bán, đảo/hủy phiếu, kiểm kê, thu/trả nợ, thu chi, báo cáo giá vốn, tính lương, ứng lương, chốt tháng và chốt năm ở cả hai sổ. Kiểm tra riêng tồn kg theo sản phẩm và loại nhôm, tiền theo phiếu và kỳ, và kỳ khóa. Cố định ngày giờ và chuẩn hóa trường động trước khi so sánh.
- **Kiểm tra cạnh tranh và hoàn tác.** Gửi đồng thời giao dịch cập nhật cùng tồn kho hoặc công nợ, gửi lại cùng mã yêu cầu và gây lỗi giữa chừng. Sau đó đối chiếu số dư, số phiếu, liên kết khoản thu và trạng thái kỳ với kết quả nghiệp vụ mong đợi. Thử ngắt ứng dụng giữa giao dịch rồi mở lại.
- **Kiểm tra chuyển máy.** Tạo bản sao lưu SQLite kèm ảnh và khôi phục từ R2 trên Windows sạch. Lặp lại đối chiếu dữ liệu và nghiệp vụ sau khi khôi phục, thử khóa sai, bản hỏng và mất mạng giữa chừng. Phải mở lại được dữ liệu đang dùng nếu khôi phục thất bại. Chỉ đổi mặc định sau khi toàn bộ ca bắt buộc đạt.

Thử nghiệm độc lập với SQLite JDBC đã xác nhận ghi số thập phân dưới dạng `TEXT`, đọc lại và cộng bằng `BigDecimal` giữ nguyên các chữ số của bốn giá trị thử, gồm số âm và giá trị sát giới hạn `DECIMAL(19,4)`. Phép so sánh SQLite `(0.1 + 0.2) = 0.3` trả về sai. Thử nghiệm này chưa kiểm tra các truy vấn và báo cáo của ứng dụng trên SQLite.

Kiểm tra phục hồi bổ sung ngày 28/11/2026 đạt 10 ca với MySQL thử nghiệm và R2 mô phỏng. Script kiểm tra launcher cũng đạt với Java mô phỏng. Với SQLite thử nghiệm, bản sao tạo bằng `VACUUM INTO` mở lại được, khớp byte và các dòng trong 46 bảng ứng dụng cùng một bảng thử số thập phân, vượt qua kiểm tra tính toàn vẹn và khóa ngoại. Ghi tiếp vào nguồn không làm thay đổi bản sao. Bản bị cắt nửa kích thước bị phát hiện. Chưa thử khôi phục SQLite kèm ảnh qua R2 trong ứng dụng desktop.

Sau khi đổi bộ đọc bản sao V2, 115 unit test backend và 4 ca tích hợp khôi phục MySQL thử nghiệm đều đạt. Thử nghiệm một bản `.ndbak` V2 mã hóa với một dòng dữ liệu đã giải mã và ghi vào bảng SQLite thử qua tham số JDBC. Giá trị `100000000000000.0001`, chuỗi tiếng Việt chứa dấu nháy đơn và mảng byte khớp khi mở lại. Phần này kiểm tra đường đọc định dạng V2 và lưu từng kiểu dữ liệu mẫu. Nghiệp vụ và khôi phục đủ các bảng trong bản SQLite vẫn chưa được nghiệm thu.

Hồi quy danh mục: dùng cùng một sản phẩm không gắn loại cho hai loại nhôm, kiểm tra bộ lọc loại trong báo cáo bán và số tồn từng cặp sản phẩm và loại. Kiểm tra form sản phẩm không có ô loại nhôm và trên phiếu phải chọn loại riêng.

Hồi quy thu nợ theo đợt: lập phiếu tháng 2, ghi thu tháng 3, kiểm tra chỉ phiếu đã chọn giảm nợ, số dư lỗi làm cả đợt hoàn tác và gửi lại cùng mã đợt không ghi trùng. Biên nhận in một dòng cho mỗi hóa đơn, QR không có số tiền.

## Kiểm thử Windows 26/11/2026 cho V47

- Kiểm tra bổ sung trên R2 thật: `R2LiveRecoveryIT` đạt 1/1, dùng một tệp mã hóa QA dưới `verification/`, kiểm tra tải lên, tải xuống, đối chiếu byte và phục hồi dữ liệu mẫu trên MySQL riêng đến V47. Dọn tệp QA và đối chiếu cấu hình R2 giữ nguyên.
- File desktop phát hành và JAR đi kèm khởi động đúng database QA riêng V47, thực hiện đăng nhập lần đầu qua API. Hai lượt điều khiển cửa sổ hết phiên trước nút chuyển database. Chưa xác nhận chuyển/quay lại bằng giao diện hoặc cài/gỡ trên Windows sạch.

- Backend chạy 104 unit test và 49 integration test MySQL, tổng 153 ca, không lỗi hoặc bỏ qua. Frontend có 11 ca Node và build đạt. Rust desktop có 4 ca và hai script kiểm tra đóng gói, chạy backend đã phục hồi đều đạt.
- System test trên MySQL riêng kiểm tra khởi tạo và phân quyền ba tài khoản, nhập/bán theo tấn, thu và trả nợ cùng kỳ, gửi lại yêu cầu thanh toán, số kg và số tiền trên Tổng quan, chi phí hoạt động, chấm công và tiền tăng ca.
- Dữ liệu QA có phiếu từ kỳ trước để kiểm tra thu và trả nợ trong tháng khóa. Gửi thiếu xác nhận hoặc sai tháng bị từ chối, xác nhận đúng tháng ghi khoản thanh toán và giữ trạng thái khóa. Trình duyệt xác minh gộp hai khoản cùng ngày thành một dòng và không cần cuộn ngang ở 408 px; lãi gộp theo ngày hiện ở hai sổ.
- API tạo 51 bản backup, giữ đúng 50 tệp, ghi nhật ký bản đã dọn. Bản mới được xác minh và dựng thành một database phục hồi riêng với Flyway V47. Phần kiểm tra R2 dùng mô phỏng; cần Windows runner sạch để chạy cài/gỡ NSIS và chuyển DB trên app đóng gói.

## Kết quả kiểm thử 26/11/2026

- Workspace V46: 100 test Java và 49 test tích hợp MySQL trên instance riêng cổng 13307 đạt. 11 test frontend, build frontend và hai test script Windows build/recovered backend đạt.
- Desktop Windows đã cài, revision `14672abb8f96`, khởi động trên DB QA riêng, báo schema V44. Xác nhận màn đăng nhập native, yêu cầu đổi mật khẩu lần đầu qua API, đăng nhập Admin vào màn Sao lưu, bấm **Sao lưu ngay** tạo `.ndbak` thành công và mở được hộp thoại **Dựng DB từ máy này**.
- Chưa nghiệm thu phục hồi bằng UI từ đầu đến cuối: chưa hoàn tất dựng DB qua nút bấm, chuyển DB, mở lại, đối chiếu dữ liệu hoặc quay lại DB trước. Chưa kiểm thử R2 và cài/gỡ bản V46. Script `test-installed-desktop.ps1` đang yêu cầu cứng schema 44, cần cập nhật cách lấy phiên bản mong đợi khi chạy với bộ cài mới.

## Backup desktop và đăng nhập Windows

- `DesktopBackupControlTest`: API backup lúc mở/đóng chỉ nhận loopback và mã đúng; từ chối thời điểm khác.
- `BackupScheduleTest`: tick lịch backend vẫn giữ quy tắc tần suất riêng.
- `RecoveryRehearsalTest`: chế độ diễn tập tắt không tạo backup hoặc gọi R2 khi đóng app.
- CI Windows build kiểm tra mã Rust lưu mật khẩu theo từng tài khoản trong Windows Credential Manager và luồng desktop gọi backup sau 30 giây, khi đóng app.

## Đang có kiểm thử đơn vị

| ID | Việc đã khóa |
| --- | --- |
| INV-03 | Hệ số quy đổi bằng 0 bị từ chối |
| INV-05 | 10 cây × 3,5 kg làm tồn giảm 35 kg |
| INV-06 | Xuất vượt tồn bị từ chối |
| INV-07 | Phiếu không còn nháp thì không xác nhận lần nữa |
| INV-09 | Giá đã chốt không đi theo giá danh mục mới |
| INV-10 | Đảo phiếu đổi dấu biến động và chỉ đảo một lần |
| INV-11 | 100 kg × 70.000 và 50 kg × 80.000 ra giá vốn 73.333,333333 |
| INV-12 | Chiết khấu làm thành tiền âm thì bị từ chối |
| INV-13 | Chi phí chuẩn lấy theo giá nhập có hiệu lực đúng ngày phiếu, không theo giá hôm nay |
| INV-14 | Sửa giá nhập về sau không đổi chi phí chuẩn của phiếu đã xác nhận |
| INV-15 | Chênh lệch giá nhập = giá vốn thực tế − giá vốn chuẩn, dương là nhập đắt hơn chuẩn |
| INV-16 | Tạo phiếu nhập lệch giá: popup xuất hiện trước khi lưu, nêu giá cũ/mới và ngày hiệu lực; chọn chỉ lưu phiếu không đổi giá chuẩn |
| INV-17 | Đổi giá hai lần cùng ngày giữ hai mốc lịch sử; mốc mới nhất là giá hiện tại |
| INV-18 | Hủy phiếu nháp rồi chuyển thùng rác và khôi phục, không gặp lỗi backend khi `trashed_at` ban đầu trống |
| ATT-01 | Tháng 2 năm nhuận có 29 ngày |
| ATT-02 | Tháng 2 năm thường có 28 ngày |
| ATT-03 | Đủ công lấy hệ số trong cấu hình |
| ATT-04 | Nửa công lấy hệ số nửa ngày trong cấu hình |
| ATT-05 | 08:00–17:00 trừ 60 phút nghỉ bằng 8 giờ |
| ATT-06 | Ca 22:00–06:00 được tính sang ngày hôm sau khi cấu hình cho phép |
| ATT-07 | Tăng ca chưa duyệt không cộng vào tiền |
| ATT-08 | Thêm/sửa tăng ca: bỏ trống đơn giá dùng cấu hình theo ngày; nhập 0 hoặc số dương dùng đúng giá nhập, tính thành tiền theo giờ và chỉ cộng vào lương khi đã duyệt; từ chối giá âm |
| ATT-09 | Mức tăng ca theo buổi theo lịch sử nhân viên; bản ghi SESSION trả đúng một buổi, lưu 0 giờ, chỉ cộng tiền khi duyệt; bản ghi HOUR cũ giữ nguyên sau V46 |
| BOOK-INT | Sổ Phân phối in phiếu xuất nội bộ có nhãn Nội bộ, Xưởng in phiếu nhập cùng cặp kể cả trước ngày đầu kỳ với nhãn Trước kỳ; tổng trong kỳ, doanh thu và công nợ không cộng sai giá chuyển. |
| STOCK-INT | Sau chuyển nội bộ trước ngày đầu kỳ Xưởng: tồn sổ và tổng nhập tích lũy vẫn có kg từ phiếu, thẻ nhập trong kỳ không cộng phiếu đó; biến động mang nhãn Nội bộ. Phiếu nhập ngoài cùng loại cũng cộng tồn. |
| MONTH-REOPEN | Mở lại tháng đã khóa khi tháng sau đang mở, kiểm tra quyền ghi tháng cũ rồi khóa lại. Từ chối mở lại tháng của sổ khác hoặc tháng có bản chốt từ tháng đó trở đi. |
| ATT-08 | Điểm danh sáng hoặc chiều hoặc cả hai đều quy đổi một công |
| FAC-01 | Hao hụt trừ số kg phế liệu đã bán và kg kiểm kê cuối năm |
| FAC-02 | Tồn 10 tấn phân bổ 8 tấn lần nhập cuối và 2 tấn lần trước; từ chối khi lịch sử không đủ |
| SEC-01 | Phân phối bị chặn nhân sự/lương và vẫn được đi vào luồng thu chi |

## Cần MySQL trước khi phát hành

Có thể nạp bộ dữ liệu 2025 theo lệnh trong `README.md` để thử chốt năm và Sổ cuối năm. Bộ dữ liệu này được kiểm tra bằng chế độ `-DryRun` trước khi ghi: 30 phiếu nhập ngoài 1.000 tấn, 100 phiếu bán Phân phối, 12 cặp phiếu chuyển nội bộ 500 tấn, 80 phiếu bán Xưởng, tồn Phân phối 1 tấn, kiểm kê Xưởng 200 kg và hao hụt ước tính 100 kg. Cần xem báo cáo 2025 của cả hai sổ, đối chiếu công nợ còn mở và khoản thu/trả nợ đầu 2026, rồi thử chốt vào ngày người dùng chọn.

INV-01, INV-02, INV-04, INV-08 và toàn bộ luồng xác nhận phiếu trong transaction. ATT-08 đến ATT-12. FIN-01 đến FIN-08. APP-01 đến APP-10, trong đó cài đặt Windows cần Rust và MySQL trên máy sạch.

Kiểm tra thêm với MySQL: chốt Xưởng lưu tồn, lãi, phải thu và phải trả theo ngày chốt do người dùng chọn; thu/trả nợ sau ngày chốt không đổi bản chụp hoặc tính lãi lần hai. Chốt Phân phối với khoảng qua 31/12 tạo bản số dư đúng tên năm; kỳ sau bắt đầu ngay ngày tiếp theo, ngày trùng/khoảng hở bị từ chối. In Sổ cuối năm phải hiện mốc của từng sổ. Phiếu Xưởng thuộc kỳ đã chốt bị khóa, phiếu sau ngày chốt được phép ghi.

Kiểm tra Sổ cuối năm với dữ liệu nhiều năm: phiếu cũ còn nợ và khoản thu/trả nợ cũ xuất hiện đúng kỳ; đối chiếu nợ tại ngày chốt và nợ hiện tại sau khi khách trả muộn; tổng kg, tiền phiếu, đã thu và còn nợ từng khách phải khớp tổng từng hóa đơn. Kiểm tra thu/chi theo ngày, tồn kho, phiếu nhập nội bộ Xưởng không tính nợ, tiền công từng người/tháng và trạng thái thưởng lễ. Phân phối không in Công thợ. Kiểm tra quyền: Xưởng/Phân phối không lấy được sổ của bên kia, Admin không truy cập được sổ. Kiểm tra bản in A4 nhiều trang, tiếng Việt và bảng dài không cắt dòng.

Kiểm tra khách tạo hồ sơ năm 2026 nhưng có phiếu bán nhập lùi ngày tháng 02/2025: Sổ cuối năm 2025 của cả Phân phối và Xưởng phải hiện khách, tiền bán và chi tiết phiếu; khách chỉ tạo năm 2026 mà chưa có phiếu trước cuối kỳ 2025 không được tự xuất hiện trong sổ 2025.

Kiểm tra bộ lọc tên năm trên Tổng quan, Báo cáo, Thu chi: khi chọn kỳ đã chốt theo Tết âm lịch, hai ngày hiển thị phải khớp bản chốt và mọi phiếu, thu chi ngoài khoảng này bị loại. Kỳ chưa chốt tiếp theo phải bắt đầu đúng ngày sau kỳ trước; Sổ cuối năm dùng cùng mốc của từng cửa hàng. Chọn khóa năm 2026, đặt tên “Kỳ 02/2026–02/2027”, lưu ngày bắt đầu 02/2026, kiểm tra doanh thu và chi phí tính từ ngày đó. Lưu riêng ngày kết thúc 02/2027; kiểm tra kỳ vẫn chưa chốt cho đến khi xác nhận Chốt năm. Thử lưu ngày kết thúc trước ngày bắt đầu, sửa kỳ đã chốt và tạo khoảng hở với kỳ trước: API phải từ chối. Đối chiếu cả Xưởng và Phân phối; không sửa phiếu thật trong bước kiểm thử này.

Kiểm tra form phiếu chi ở cả hai sổ có đúng năm lựa chọn mới; lưu từng mục và xác nhận danh sách, chi tiết, Sổ cuối năm hiển thị tên khoản chi. Xác nhận bốn khoản đầu tính vào chi phí hoạt động, khoản sửa chữa vào bảo trì, và chi trả phiếu nhập vẫn chỉ ghi trên phiếu nhập.

Kiểm tra mở trang Tiền công hoặc tải lại trang nhiều lần liên tiếp khi kỳ tháng chưa có: các yêu cầu tạo/lấy kỳ đồng thời phải cùng trả về một kỳ, không hiện lỗi ràng buộc trùng `(period_year, period_month)`.
# Kiểm thử bổ sung cho báo cáo lãi gộp hóa đơn

- Nếu một dòng thiếu giá tham khảo hoặc giá tham khảo bằng 0, lãi của hóa đơn và tổng tháng phải để trống thay vì coi giá vốn bằng 0.
- Cặp sản phẩm/loại từng có biến động kho nhưng hiện tồn 0 vẫn phải xuất hiện trong popup kiểm kê Phân phối để ghi nhận bằng chứng đã cân.

## Kiểm tra màn hình tổng hợp theo yêu cầu

- Khách mua: bốn tổng số kg giao, tiền hàng phải thu, tiền đã thu thực tế, nợ; lọc danh sách khách và mở từng hóa đơn xem dòng hàng, thanh toán.
- Tồn kho Phân phối: tổng tiền hàng nhập lấy dòng phiếu nhập còn hiệu lực, không lấy giá trị tồn sổ bằng 0; tồn kg giảm khi xác nhận bán. Xưởng: tổng vụn bằng vụn đã bán cộng vụn chưa bán trong bản kiểm kê, phiếu bán không trừ tồn.
- Đồng bộ danh mục lần hai giữ giá bán, mô tả và trạng thái riêng của Xưởng; chỉ tên/ảnh SP và giá nhập tham khảo được cập nhật. Giá bán mới vẫn cần xem hoặc xác nhận giữ nguyên.

## Kiểm thử responsive

Xem [biên bản rà soát responsive](responsive-audit.md). Quét các route chính ở 1920×1080, 1600×900, 1366×768, 1280×720, 1024×768 và 900×600; kiểm tra chiều rộng trang và vùng nội dung, thanh cuộn riêng của bảng nhiều cột, menu Drawer dưới 1200 px, modal nhập/bán thấp 600 px và footer luôn dùng được. Kiểm tra sáng/tối cho modal, trạng thái dữ liệu dài, dropdown, thông báo, bản xem trước PDF và các vai trò Admin/Phân phối/Xưởng khi có phiên tương ứng.

Trong môi trường dev, script cấp mật khẩu khởi tạo `1234567` và buộc đổi; bản production sinh mật khẩu ngẫu nhiên riêng cho tài khoản mới. Kiểm tra form dev và production không điền mật khẩu khởi tạo. Trên web, đăng nhập thành công, lưu hoặc cập nhật mật khẩu trong trình duyệt, mở lại trang và kiểm tra tự điền. Khởi động lại không ghi đè hash hoặc trạng thái tài khoản đã có. Backup mới giữ hash của ba tài khoản vận hành trong archive mã hóa; sau dựng DB thử cần kiểm tra đăng nhập bằng mật khẩu cũ. Backup cũ vẫn dùng bootstrap cho tài khoản thiếu.
Hồi quy xác nhận mật khẩu bắt buộc: nhập đúng mật khẩu hiện tại và cùng giá trị ở hai ô mới phải hoàn tất, giữ hash và thu hồi token cũ; nhập sai mật khẩu hiện tại vẫn bị từ chối.

# Kiểm thử lọc và chốt tháng

- Chọn kỳ bắt đầu 18/02/2025: Tổng quan mặc định tháng 02/2025, trạng thái Chưa mở; bấm Mở tháng để ghi phiếu. Tổng quan, phiếu kho, Thu chi, Báo cáo và Khách mua chỉ lấy ngày 18–28/02; phiếu ngày 17/02 bị chặn.
- Không thể mở tháng 03/2025 trước khi khóa 02/2025. Sau khi khóa tháng 02, không thể sửa/đảo phiếu tháng 02; mở tháng 03 rồi mới tạo phiếu tháng 03. Chốt năm cần khóa tháng cuối kỳ.
- Chọn năm 2025, mở Chấm công và Tiền công: mặc định tháng bắt đầu kỳ, không tự tạo kỳ công 2026. Chọn tháng khác trong cùng kỳ khi bỏ bộ lọc tháng.
- Xưởng phải chốt kỳ công trước khi chốt tháng; Phân phối không cần kỳ công. Sau chốt, backend từ chối tạo/sửa/xác nhận/hủy/đảo phiếu, sửa chấm công và mở lại kỳ công tháng đó.
- Thanh toán nợ của phiếu tháng đã chốt được phép ghi vào tháng mới đang mở; ngày thanh toán vẫn là ngày thực tế. Chốt tháng không thay đổi số dư tồn/công nợ hoặc trạng thái chốt năm.
- Với phiếu lập 12/02, kiểm tra form gợi ý ngày từ 12/02 trở đi, API từ chối ghi khoản ngày 10/02, và khoản cũ ngày 10/02 được đánh dấu trong chi tiết. Với phiếu đã thanh toán, kiểm tra lần sửa dời ngày lập qua ngày thanh toán bị từ chối.

# Rà soát backup/restore 15/11/2026

- Chạy `backend/mvnw.cmd test`: kiểm tra phân quyền GET/POST/PUT/PATCH/DELETE của `/api/v1/backups/**` cho ba vai trò và chặn restore trực tiếp trước khi gọi service.
- Chạy `frontend/npm run build` và kiểm tra cảnh báo khôi phục tạm khóa chỉ hiện ở màn Admin.
- Kiểm tra không đăng nhập nhận 401 bằng HTTP trên backend local; không gọi restore với database làm việc.
- Cần thêm integration test MySQL trên database thử riêng, restore V2 và chuyển database có thể quay lại trước khi mở lại chức năng khôi phục.

22/11: CI Windows chạy `cargo check --locked` cho các lệnh Tauri chuyển/quay lại DB. Trước khi phát hành bộ cài mới, cần kiểm thử desktop thực trên máy thử: dựng từ R2, chuyển DB, thấy tài khoản mới, đóng/mở lại, tạo backup local, cấu hình R2, quay lại DB trước, và lỗi MySQL phải quay lại an toàn. `npm run build`, `node --test tests/*.test.mjs` và Maven test không thay thế kiểm thử Tauri này.
- Bootstrap: ba tài khoản mới trên bản production nhận mật khẩu ngẫu nhiên riêng trong tệp quyền chủ máy; môi trường dev vẫn dùng `1234567`; tài khoản cũ không bị cập nhật.
# Kiểm thử backup mã hóa và R2

- Trước khi reset nghiệp vụ trên DB thật, xuất toàn bộ MySQL, xác minh số bảng/kết thúc dump; chạy nội dung `reset-business-data.sql` với `ROLLBACK` trên giao dịch thử và xác nhận các bảng nghiệp vụ về 0, bảng tài khoản/cấu hình giữ nguyên. Sau reset thật, đọc lại các số dòng và trạng thái backend.

- `BackupScheduleTest`: lần tick đầu sau khi mở ứng dụng tạo backup dù chưa đủ chu kỳ 4 giờ; mở lại trong 5 phút không tạo bản trùng; các tick tiếp theo vẫn tuân thủ chu kỳ.
- `RecoveryRehearsalTest`: chế độ dựng thử không tạo bản khởi động hay bản khi đóng. Luồng đóng Tauri → stdin Java → backup → R2 cần kiểm tra thêm trên bộ cài Windows mới; Maven không kiểm thử mã Rust.

- `EncryptedBackupCodecTest`: round-trip Unicode, GZIP, sai khóa và archive bị sửa.
- `RecoveryKeyServiceTest`: khóa tồn tại sau khởi động lại, xuất/nhập máy mới, từ chối ghi đè.
- `R2CloudServiceTest`: khóa không trả lại từ API/cấu hình và endpoint ngoài R2 bị chặn.
- `CloudBackupServiceTest` kiểm tra kho R2 giả lập với 2 và 52 ngày. Giữ bản mới nhất theo giờ tạo mỗi ngày, tối đa 50 ngày. Không tải lại bản cũ khi nối mạng, không dọn khi mất mạng hoặc thiếu manifest. Kiểm tra dọn cả archive và manifest, giữ tệp ngoài phạm vi và bản trên máy.
- `CloudBackupServiceTest`: mock S3, upload archive + manifest, xác minh và không upload trùng.
- `StagedRestoreServiceTest`: URL database thử không trỏ vào database đang dùng.
- `StagedRestoreMysqlIT` chạy riêng khi đặt `ALUMINUM_TEST_DB_URL` (phải trỏ tên `aluminum_backup_test` trên `127.0.0.1`), `ALUMINUM_TEST_DB_USERNAME`, `ALUMINUM_TEST_DB_PASSWORD`; test tạo một database mới `aluminum_restore_*`, không xóa database nào. Không chạy mặc định nếu thiếu biến môi trường.
- Đã chạy một lần với tài khoản ứng dụng `aluminum_app`: MySQL từ chối `CREATE DATABASE` (1044). Dùng tài khoản kiểm thử có quyền tạo DB cho bài này; không dùng database đang làm việc.
- Test cần chạy riêng trước nghiệm thu trên PC B: cấu hình token R2 mới, tạo backup chứa dữ liệu cả hai sổ và ảnh, tải archive về máy khác, nhập recovery key, dựng database thử, đối chiếu phiếu/công nợ/tồn/ảnh. Chưa có test chuyển database hoạt động và rollback; API restore trực tiếp vẫn khóa.
# Bản in khách hàng và công thợ

- Ở chi tiết khách Phân phối/Xưởng, lọc ngày lập phiếu và trạng thái thanh toán, in PDF: phiếu mới trước; các lần trả ghi đúng ngày; tổng tiền/đã trả/còn nợ cuối bản bằng tổng đúng các phiếu lọc. Phiếu nội bộ cộng kg nhưng không cộng giá chuyển vào công nợ.
- Ở Tiền công Xưởng, chọn tháng rồi in: đối chiếu từng ngày sáng/chiều, số công, tăng ca đã duyệt, thưởng ngày với bảng chấm công; đối chiếu khoản lương và tổng thực lĩnh với bảng kỳ công. Kỳ chưa chốt ghi tạm tính; tiền ứng cũ không có ngày thì không tự tạo ngày giả.

## Bổ sung 19/11/2026

Chạy frontend npm run build và backend mvnw.cmd test. MySQL riêng: sao chép scripts/test-mysql-env.local.example.ps1 thành scripts/test-mysql-env.local.ps1, điền cục bộ rồi chạy scripts/test-mysql.ps1. Chưa coi các ca tích hợp đã đạt khi chưa cấu hình và chạy. Xem audit-progress-20261119.md.

## Audit bổ sung 19/11 — đã thực thi trên MySQL riêng

StockLifecycleMysqlIT có 12 ca: sửa và rollback, thanh toán lặp/đồng thời, Xưởng giữ tồn, đảo đơn/cặp nội bộ, lãi chuyển nội bộ, giá tham khảo0, nợ kỳ sau và snapshot tháng. StagedRestoreMysqlIT có 2 ca SQL/ảnh và từ chối FK mồ côi. 74 unit test và 14 integration test đạt. Chưa chạy UI/PDF/NSIS. Xem audit-followup-20261119.md để không nhầm coverage hiện tại là toàn bộ checklist.

## Chuyển tồn theo loại

StockLifecycleMysqlIT thêm4 ca theo hai sổ: chốt200kg+400kg và đọc đầu tháng/năm kế tiếp; tổng600kg, từng loại giữ nguyên, reload không tăng phiếu, bản năm được ưu tiên khi cùng chốt tháng. Bỏ qua một tháng chưa chốt phải báo không có nguồn liền trước. FlywayV42 chỉ chạy trên server thử13307.

Kết quả lượt chuyển tồn:74 unit test,18 integration test MySQL riêng,0 lỗi; frontend build đạt. Flyway42 migrate thành công trên DB thử. Chưa áp dụng V42 vào database thật, chưa kiểm thử UI trực quan.

Regression monthlyCountNeedsOnlyRawKgAndAnnualScrapCanStillBeRecordedLater: chỉ gửi kg nguyên liệu, openingValue/scrapKg/scrapValue null; lưu thành công, profit chưa đủ dữ liệu để null; không tạo bản chốt năm hoặc giả bằng chứng kiểm kê năm.

Ở Chốt sổ tháng Xưởng, chọn tháng chỉ có phiếu giao 1.000 kg và có phiếu nhập/giao từ kỳ trước. Kiểm tra nhập tháng bằng 0, giao tháng bằng 1.000 kg và tồn chuyển sang nằm ở cột riêng. Kiểm tra giới hạn số cân trên giao diện và khi lưu.

Nếu đã nhập kg vụn nhưng chưa có giá trị, endingValue và profit tháng để null; kg vẫn lưu và chuyển theo loại, không biến giá trị vụn chưa biết thành0 ở tháng sau. Đã kiểm tra74 unit test,6 ca MySQL liên quan và build frontend. Không kiểm thử UI trực quan trong lượt này.

## Audit tại b290e3c — bộ hồi quy bổ sung

Lệnh backend đầy đủ: `mvnw.cmd '-Dtest=*Test,*MysqlIT' package` với ALUMINUM_TEST_DB_URL/USERNAME/PASSWORD của server thử riêng, APPDATA riêng. Chạy trong bản sao để không kích hoạt DevTools backend đang làm việc. BackupBusinessMysqlIT so SQL/ảnh/timestamps và18 bảng chính của hai sổ; kiểm tra thiếu ảnh và giới hạn FK tác giả kỳ công. CloudBackupServiceTest có ca mất mạng/retry dùng S3 mock.

StockLifecycleMysqlIT bổ sung7 ca: thu đủ/retry, nhiều dòng, từ chối5 thao tác trong tháng khóa, chuyển tồn tháng12→tháng1 với đổi tên/ngừng dùng/cô lập shop, lương+OT+ứng+trả+khóa, race khóa tháng/ghi phiếu, hóa đơn30/10 thu30/10 và10/11. V43 khớp CHECK với thực lĩnh đã trừ ứng trong code. Không được bỏ CHECK để cho test qua hoặc sửa tiền lịch sử.

Xem audit-b290-20261119.md để biết kết quả cuối, các log tái hiện và phạm vi NOT_TESTED. Smoke responsive3 trang không thay thế UI/PDF nhiều dòng hoặc bộ cài NSIS. Recovery end-to-end vẫn NOT_VERIFIED, restore production vẫn503.

Kết quả cuối audit b290e3c:75 unit +27 MySQL integration =102 test,0 lỗi,0 skip; package JAR và frontend build đạt. Flyway43 chỉ chạy trên DB thử. Không đổi định nghĩa thu/nợ: ca30/10→10/11 xác nhận doanh thu152m tháng10, tiền thực nhận50m tháng10 và102m tháng11, đã thu từ hóa đơn tháng10 đến nay152m, nợ snapshot102m giữ nguyên, hiện tạiPAID. Không coi kết quả này là nghiệm thu PDF/NSIS hoặc recovery toàn bộ.

## Audit tiếp theo main b361221

Kết quả tổng hợp75 unit +40 MySQL integration đều0 lỗi/0 skip; frontend5 test readiness đạt và build đạt. Toàn bộ115 ca backend đã được chạy trong lượt này: lần đầy đủ114 ca trước ca stale-snapshot mới; lần cuối105 ca (toàn bộ unit và30 lifecycle kho) sau sửa guard stale-snapshot. Các ca backup/capacity/upgrade không đổi sau lượt đầy đủ. Xem docs/audit-next-main.md và logs .runtime/audit-next.

PayrollMigrationMysqlIT nâng schema42 sang43 trên6 fixture. BackupCapacityMysqlIT khôi phục520 dòng/33,28 triệu ký tự, từ chối34,56 triệu ký tự, giữ bản hợp lệ và không upload bản lỗi. StockLifecycleMysqlIT bổ sung6 ca:3 writer/close, snapshot cũ không được vào kỳ vừa chốt,2 request snapshot và2 request đảo cùng cặp nội bộ. Frontend: node --test tests/system-readiness.test.mjs.

UI riêng5174/18080 trên database giả:170 lượt đo Phân phối/Xưởng ở5 viewport sáng/tối, không tràn ngang toàn trang; modal bán10 dòng và modal lịch backup vẫn thấy footer. Bản xem trước sổ40 hóa đơn đối chiếu4.000.000/950.000/3.050.000đ. In trong IAB bị treo, PDF thực tế NOT_TESTED; không coi preview là PDF đạt. Cargo/NSIS/máy sạch chưa nghiệm thu. Không sửa DB nghiệp vụ hoặc migration V1–V43, không commit/push.

## Nghiệm thu bổ sung 20/11

`mvnw.cmd -o '-Dtest=*Test,*MysqlIT' package` trên MySQL riêng13307 đạt120 ca,0 lỗi/bỏ qua trước khi bổ sung SQL policy. Sau giới hạn SQL, chạy lại toàn bộ unit và các suite BackupBusinessMysqlIT, BackupCapacityMysqlIT, StagedRestoreMysqlIT. Không đọc/ghi database nghiệp vụ. Xem completion-20261120.md để biết kết quả cuối.

Hồi quy mới: V44 giữ cả4 FK tác giả nghiệp vụ và nhật ký, không mang hash cũ/không kích hoạt lại actor; máy mới trùngID không bị đổi tài khoản. Đảo phiếu quá khứ giữ ngày phiếu và biến động, chốt tháng phải đợi; đảo cặp từ hai bên đồng thời không deadlock. SQL policy từ chối USE/DROP, tên bảng có schema, biểu thức/hàm và nhiều câu lệnh trước khi tạo DB. Kiểm tra dấu nháy tiếng Việt khi session có NO_BACKSLASH_ESCAPES. Test V42→V43 giới hạn target43 để không nhầm với migration mới hơn.

`node --test tests/*.test.mjs`: readiness và template sổ40 hóa đơn. `scripts/test-windows-build.ps1`: mô phỏng lỗi Maven/npm/Tauri, không dùng JAR cũ khi lỗi. `scripts/test-recovered-backend.ps1`: chỉ chọn DB thử đúng profile, tách APPDATA/ảnh/credentials, trả env cũ sau chạy và từ chối URL aluminum_app. CI chạy các ca này; bộ cài NSIS có workflow thủ công chờ Verify.

21/11: `scripts/test-recovered-backend.ps1` kiểm tra thêm launcher khi nằm cạnh JAR như trong bộ cài và khóa JWT riêng cho hồ sơ phục hồi. `scripts/test-windows-build.ps1` kiểm tra script launcher được đưa vào tài nguyên khi build. UI Sao lưu có các bước lấy object từ R2 trên máy mới; phiếu nháp trình duyệt hiển thị cả kỳ khác và có thao tác xóa xác nhận. Hộp Khóa tháng hiển thị khoảng ngày cần đối chiếu. Kiểm thử trên máy mới vật lý vẫn phải thực hiện riêng.

Lượt 21/11: `mvnw.cmd -q test` đạt 114 ca backend, 0 lỗi; `npm run build` và `node --test tests/*.test.mjs` đạt 10/10 frontend; cả hai script self-test Windows đạt. `R2LiveRecoveryIT` chạy riêng trên MySQL thử loopback 13307 và cấu hình R2 đã có: 1 ca đạt, 0 lỗi/bỏ qua; fixture mã hóa `verification/UUID` được PUT/HEAD/GET, giải mã và dựng DB riêng đến Flyway V44, sau đó xóa đúng object fixture và dừng MySQL thử. Không dùng bản sao dữ liệu nghiệp vụ hoặc DB thật. Chưa thử bộ cài mới trên máy Windows sạch.

Chạy thêm `BackupBusinessMysqlIT` và `StagedRestoreMysqlIT` trên cùng loại MySQL thử: 4 ca đạt, 0 lỗi/bỏ qua, kiểm tra hai sổ, quan hệ phiếu/thanh toán, ảnh, thời điểm lịch sử và các trường hợp staging từ chối dữ liệu sai. Cổng13307 được xác nhận không còn listener sau lượt thử.

`R2LatestBackupReadIT` là bài opt-in chỉ đọc R2, yêu cầu `ALUMINUM_TEST_R2_CONFIG_FILE` và `ALUMINUM_TEST_RECOVERY_KEY_FILE` trên Windows. Lượt21/11 đạt1 ca,0 lỗi/bỏ qua: object mới nhất `backups/aluminum-scheduled-20261120-232730-973.ndbak` tải ngày20/11/2026 23:27 giờ Việt Nam, khớp kích thước/SHA-256 metadata và giải mã AES-GCM bằng khóa phục hồi hiện có. Tệp tạm do JUnit dọn; không ghi/xóa object R2 và không in nội dung backup. Bài này chứng minh archive hiện có đọc và giải mã được, không thay cho diễn tập chuyển máy vật lý.

PDF thực tế bằng Chrome headless từ template cuối: Phân phối30 trang, Xưởng32 trang, mỗi sổ40 hóa đơn, một hóa đơn65 dòng, có lương/ứng theo ngày ở Xưởng. Python pdfplumber kiểm tra đủ mã phiếu và tổng4.000.000/3.000.000/1.000.000đ, không trang trắng hoặc chữ ngoài trang. Đã render PNG và xem phần hóa đơn dài/lương. Chưa thay thế nghiệm thu hộp thoại in Tauri hoặc máy vật lý khác.

R2 thật: R2LiveRecoveryIT chạy opt-in với ALUMINUM_TEST_R2_CONFIG_FILE và các biến MySQL thử. PUT/HEAD/GET fixture AES dưới verification/UUID, so byte, giải mã/dựng DB kiểm tra tiếng Việt, chỉ xóa object test mới tạo và giữ nguyên bytes file cấu hình. Đạt1 ca,0 lỗi/bỏ qua. Không chạy test này trong CI thường và không nhập secret vào repo.

Diễn tập JAR từ profile đã phục hồi: đăng nhập/đổi mật khẩu bootstrap, kiểm tra quyền Admin, Phân phối trả đủ và Xưởng trả một phần/còn nợ, nhập nội bộ; actor lịch sử không đăng nhập được. Không thay tài khoản/DB cũ. Kết quả tại completion-recovery-e2e.json trong .runtime; đã dừng sạch tiến trình thử.

CI Windows: script tự kiểm thử phải thoát0 sau khi bắt các lỗi native giả lập. Đã tái hiện wrapper GitHub pwsh kế thừa LASTEXITCODE còn9 dù các assert đạt; cả hai self-test có exit0 sau finally. Kiểm tra bằng pwsh -Command gọi script rồi truyền LASTEXITCODE như runner thật; lỗi assert vẫn thoát khác0.

ProductionCopyUpgradeIT là test opt-in trên bản dump riêng, chỉ nhận127.0.0.1:13308/aluminum_test_upgrade_UUID. Đối chiếu hash đã sắp xếp của từng giá trị cột cũ, không ghi/hash ra dữ liệu người dùng. Chạy trên bản sao DB thật V44 đạt:46 bảng,489 dòng giữ nguyên,0 dòng tiền công sai công thức, Flyway hợp lệ và chạy lại không có migration. Tài khoản vận hành không có quyền MySQL events nên dump chỉ lấy bảng/trigger mà dự án sử dụng; dự án dùng lịch Java. Nguồn3306 chỉ đọc, bản tạm/root password ngẫu nhiên nằm trong thư mục chỉ chủ máy đọc và được dọn sau kiểm tra.

Workflow Test installed Windows candidate lấy artifact từ lần đóng gói thành công và dùng Windows runner tạm. Kịch bản xác nhận NSIS cài/gỡ, JAR đi kèm, backend SQLite đúng schema và commit, cùng việc đóng app dừng backend. Windows UI Automation xác nhận hai ô mật khẩu và nút lưu trên màn hình đặt mật khẩu lần đầu, rồi lưu ảnh. Kịch bản gọi API thiết lập mật khẩu mới cho ba tài khoản thử và đăng nhập lại bằng tài khoản admin.

Cargo.lock được lấy từ đúng artifact Windows đã build đạt và đưa vào repository; workflow đóng gói kiểm tra metadata --locked và từ chối nếu build tự đổi lockfile. Không cập nhật phiên bản crate ngoài bộ đã được build/kiểm tra.


StockLifecycleMysqlIT có ca phiếu giấy với giá vốn nhập tay, sửa ngày thanh toán qua tháng đã khóa và đối chiếu lãi sau bảo dưỡng. Chạy opt-in trên MySQL riêng. Kiểm tra thêm Xưởng có công thợ và tiền ứng, không ghi hai lần chi phí công.

Thử chốt sổ tháng Phân phối với tồn 1.000 kg, cân 970 kg và vụn 10 kg. Đối chiếu tồn mới 970 kg, hao hụt thuần 20 kg và chỉ một chứng từ giảm kho khi thử xác nhận lại. Kiểm tra chốt năm độc lập với bản chốt tháng.


Kiểm tra menu Kiểm kê & chốt sổ có hai mục cho cả Xưởng và Phân phối. /chot-nam hiện phạm vi ngày của kỳ. Tổng quan mở/khóa tháng và dẫn đến Chốt năm.


StockLifecycleMysqlIT kiểm tra từ chối mốc kết thúc loại chứng từ đã ghi, chấp nhận ngày bao gồm chứng từ và từ chối đổi ngày đầu khi tháng đã mở. Kiểm tra thêm trên Tổng quan rằng mốc đầu mới chuyển bộ chọn sang đúng tháng.


Kiểm tra endpoint bàn giao từ chối thiếu token. Kiểm thử desktop cần build Tauri, chạy launcher dev mặc định, chọn bản phục hồi, xác nhận backend mới đúng tên DB và thử quay lại DB gốc/ảnh gốc. Kiểm tra backend không bật bàn giao và cổng của dịch vụ khác.

StockLifecycleMysqlIT kiểm tra sửa phiếu chi giữ mã, đổi số tiền và người chi trên cùng chứng từ, từ chối khi tháng đã khóa.

Hồi quy desktop: đang dùng DB phục hồi, dựng thêm DB từ bản local hoặc R2, kiểm tra hồ sơ nằm trong thư mục con trực tiếp của `restore-staging` chính rồi bấm **Dùng dữ liệu này**.

Bộ dữ liệu mẫu kiểm tra trong giao dịch rằng Xưởng có đủ khoản nước bánh 30.000 đồng theo số ngày trong năm, 12 kỳ công, 240 ca tăng và ba mức thời lượng. Cả hai sổ có khách đã trả đủ, trả một phần, chưa trả, trả nhiều lần và trả nợ chuyển kỳ.
Bộ lọc Tổng quan cần đối chiếu thẻ nhập/giao, bảng giao theo loại và biểu đồ khi đổi giữa tháng và từ đầu kỳ mà vẫn giữ tháng làm việc. Lãi gộp theo ngày cần đối chiếu nhiều hóa đơn cùng ngày, phiếu nội bộ và ngày có hóa đơn thiếu giá vốn ở cả hai vai trò.
Hồi quy thu và trả nợ chuyển kỳ trong tháng đã khóa: yêu cầu thường bị từ chối, xác nhận riêng cho phép ghi đúng ngày nếu kỳ năm còn mở. Kiểm tra tháng chọn sai, tháng chưa mở, kỳ năm đã chốt và phiếu lập trong kỳ đều bị từ chối.
Hồi quy Công nợ: đang xem tháng 02/2026, mở thu và trả nợ phiếu 2025, chọn ngày 25/03/2026 và kiểm tra xác nhận dùng tháng 03/2026. Ngày thuộc tháng đã khóa hiện cảnh báo ngay trong lần xác nhận; tháng chưa mở báo lỗi tại ô ngày.
Hồi quy giữ backup trên máy: tạo 52 bản đã ghi nhận, kiểm tra 50 bản mới nhất còn tồn tại và hai bản cũ đã dọn. Bảo toàn tệp ngoài thư mục cấu hình và tệp có checksum sai.
# Kiểm tra công nợ khi quyết toán Xưởng

- Với phiếu bán và phiếu nhập từ kỳ trước có thanh toán một phần trong tháng đang xem, đối chiếu số lúc mở kỳ, số đã thu hoặc trả trong kỳ và số còn lại cuối kỳ ở cả hai phần. Khoản thanh toán sau ngày kết thúc không làm giảm số cuối kỳ đang xem.

- Mở Báo cáo cho kỳ có ngày bắt đầu đã lưu, chưa chốt và đã kéo dài quá 400 ngày. Kiểm tra chế độ Cả năm tải đủ khoảng kỳ và không hiện lỗi giới hạn ngày.
- Trên cơ sở dữ liệu thử, mở lại kiểm kê năm cho mỗi sổ, sửa số cân và chốt lại. Kiểm tra bản chốt mới, tồn chuyển kỳ và nhật ký. Kiểm tra từ chối khi có bản chốt phụ thuộc hoặc Phân phối đã phát sinh kho sau ngày chốt.
- Chốt kỳ năm khi tháng cuối còn mở, sau đó mở tháng đầu kỳ tiếp theo. Xác nhận tháng mới mở được và vẫn chặn mở thêm tháng nếu tháng của kỳ mới chưa khóa.
- Kiểm kê Phân phối khi chưa có bản chốt trước đó phải không lỗi vì ngày chốt trống; ca chốt kỳ sau kiểm kê dùng đồng hồ kiểm thử sau ngày kết thúc kỳ để giữ quy tắc không chốt ngày tương lai.
- Kiểm tra kỳ Xưởng đầu tiên có phiếu bán trước ngày mở kỳ và phiếu trong kỳ: tổng kg đã giao chỉ cộng phiếu trong kỳ. Kiểm tra sáu ô Tồn kho dùng cùng khoảng ngày trên màn hình.
- Xem công nợ kỳ cũ có một lần thanh toán trong kỳ và một lần sau kỳ. Kiểm tra cả hai hiện trong lịch sử, tổng trong kỳ chỉ có khoản trong kỳ và nút ẩn nếu hiện tại đã trả đủ. Với phiếu còn nợ, chọn ngày thực trả trong kỳ khác đã mở và đối chiếu Thu chi.
- Kiểm tra danh sách kỳ với hai kỳ ngắn cùng năm và một kỳ qua 31/12. Chọn từng kỳ, đối chiếu khoảng ngày, trạng thái và tháng gợi ý. Sau khi chốt kỳ mới nhất, kiểm tra ngày bắt đầu gợi ý của kỳ tiếp theo.
- Mở kiểm kê Xưởng ở kỳ mới sau khi chốt kỳ trước có nhập, giao và còn tồn. Kiểm tra nhập/giao bằng 0 nếu kỳ mới chưa phát sinh, tồn đầu kỳ bằng số kiểm kê trước, và lưu được số cân bằng lượng chuyển sang.
- Với kỳ cũ chỉ có bản chốt số dư tổng và theo loại, kiểm tra kỳ kế tiếp lấy cả hai nguồn tồn đầu kỳ dù thiếu hồ sơ kiểm kê chi tiết của kỳ cũ.
- Chọn một kỳ ở Tổng quan rồi mở Báo cáo, Thu chi, Công nợ, Tồn kho, Quyết toán Xưởng, Chốt kỳ và Sổ cuối kỳ. Đối chiếu khoảng ngày và dữ liệu mới sau khi đổi kỳ, kể cả khi mở lại liên kết kiểm kê cũ có `?year=`. Bản in lấy cả kỳ đã chọn.
- Đổi riêng giá bán kg từ form sửa loại rồi kiểm tra mốc mới giữ đủ giá nhập, giá bán tạ và tấn. Áp dụng lại bộ giá cũ cùng ngày. Kiểm tra mốc cũ giữ nguyên và mốc mới áp dụng đủ bốn giá. Dòng thiếu giá bán không áp dụng được.
- Với mốc đang áp dụng chưa lưu giá bán, kiểm tra lịch sử lấy đủ ba giá bán hiện tại. Lưu loại với bộ giá cũ rồi đổi giá bán, kiểm tra mốc cũ giữ đủ giá và lần lưu không đổi không sinh mốc trùng.

Thêm một ngày lễ tương lai trong tháng chưa mở. Kiểm tra dòng mới xuất hiện ngay sau khi lưu và phần Chi tiết vẫn yêu cầu mở tháng để ghi thưởng.

Tại tháng giao hai kỳ, đối chiếu danh sách nhập/bán và hao hụt với khoảng lọc. Mở tháng cũ có biến động kho sau đó để kiểm tra tồn lịch sử và lý do chặn điều chỉnh. Đối chiếu giá trị tồn cuối khoảng xem với lớp nhập tại mốc, gồm trường hợp thiếu lớp.

- Hồi quy script phục hồi local: `scripts/test-restore-script.ps1` (được gọi bởi `scripts/test-recovered-backend.ps1`) giả lập HTTP để xác nhận chỉ gọi login và `/backups/{id}/prepare`, không gọi restore trực tiếp; từ chối lỗi đăng nhập và phản hồi không có hồ sơ staging. Kiểm thử này không thay thế diễn tập với backend và tệp SQLite thật.

- `CloudBackupServiceTest` kiểm tra marker V2 qua luồng giải mã: dữ liệu Unicode, khoảng trắng cuối hợp lệ, marker thiếu, dữ liệu thừa sau marker và archive bị sửa authentication tag. Không thay thế kiểm thử dung lượng staging.

Kiểm tra chạy web trước và sau khi mở desktop. Xác nhận `/api/v1/system/ready` trên cổng 15001 và 18080 cùng tên SQLite, phiên bản và trạng thái. Khi đóng app, web phải mất kết nối và chỉ hoạt động lại với backend desktop. Thử sai tên DB để kiểm tra launcher từ chối. Kiểm thử riêng dùng cặp cổng 15000 và 18081.

Công nợ nhà cung cấp: xác nhận phiếu có cước, lưu hồ sơ từ phiếu, trả tiền hàng hai lần và đối chiếu số còn nợ. Kiểm tra gợi ý tên đã lưu, gắn phiếu cũ và phạm vi từng cửa hàng.

Sổ cũ: kiểm tra thêm, sửa, xóa số dư, ngày hiệu lực, gửi lặp và giữ nguyên tổng tiền hàng và phiếu thu.

SqliteBusinessLifecycleTest đối chiếu 96,646,000 đ tiền hàng với 96,500,000 đ thực thu và 146,000 đ giảm, thử gửi lại, sửa, hủy hiệu lực và từ chối vượt nợ.

StockLifecycleSqliteTest kiểm tra lô mua lại, giá tham chiếu thường, xuất 6 kg lô cùng 4 kg nguồn thường, tranh chấp hai phiếu, đảo phiếu và đối chiếu tồn lô lịch sử.

Ca thu nợ nhiều hóa đơn kiểm tra sửa thông tin đồng loạt, từ chối đổi tổng tiền của lần thu đã phân bổ và giữ số tiền phân bổ khi sửa.

Bán hàng Xưởng → Nhập nhiều phiếu bán. Nhập 49 kg và 4.5 kg trên hai phiếu, kiểm tra tổng 53.5 kg. Đổi 4.5 thành 1234.5, rời ô và kiểm tra ô cùng tổng phiếu hiển thị 1,234.5 kg, tổng đợt 1,283.5 kg và dữ liệu gửi đi là 1234.5. Kiểm thử định dạng trong `frontend/tests/weight-input.test.mjs`.

Nhập nhiều phiếu Xưởng trên màn hình rộng và hẹp. Gõ tên mới, chuyển sang ô kg, sao chép dòng và sửa riêng khối lượng bản sao. Kiểm tra vị trí, tổng tiền, giữ tên khi mở lại nháp và khi hủy thêm sản phẩm. Dùng cùng tên trên hai phiếu và thêm một tên khác. Kiểm tra hộp thoại chỉ liệt kê hai tên, sau khi lưu gắn đúng mã cho từng dòng. Chỉ gửi cả đợt khi bấm Tạo phiếu lần nữa.
