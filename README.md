# Quản lý hàng hóa nhôm

Ứng dụng desktop một máy cho cửa hàng nhôm: React + Vite + Tauri, Spring Boot và SQLite nhúng duy nhất.

Ứng dụng có hai sổ Xưởng sản xuất và Phân phối nhôm khối; các vai trò Admin, Xưởng và Phân phối có quyền khác nhau. Các màn hình sản phẩm, phiếu nhập/bán, khách mua, thu chi, báo cáo, quyết toán xưởng và nhân sự xưởng đã được nối với backend. Tra cứu chức năng theo màn hình và module tại [docs/feature.md](docs/feature.md); quy tắc đọc/cập nhật tài liệu nằm trong [AGENTS.md](AGENTS.md).

## Cần có trên máy

- JDK 17
- Node.js 20
- SQLite được nhúng sẵn trong backend (`sqlite-jdbc` + Flyway `db/sqlite`), không cần cài đặt hay khởi tạo database server ngoài
- Rust và Cargo khi đóng gói cửa sổ Tauri

## Cơ sở dữ liệu SQLite & nâng cấp

- **Dữ liệu của desktop và web trên máy** nằm trong `%APPDATA%\AluminumManagerSqlite\AluminumManager`. Desktop mở `aluminum_app_sqlite.sqlite` hoặc hồ sơ đã chọn trong `active-recovery.json`. Web kết nối tới backend của desktop.
- **Khởi động lần đầu**: backend tự tạo thư mục dữ liệu, tệp SQLite và chạy Flyway migration (`backend/src/main/resources/db/sqlite/V48..V51`) tự động.
- **Khi phát triển local**: mặc định lưu tại `${user.home}\.aluminum-manager\aluminum_app_sqlite.sqlite`. Có thể copy `scripts\dev-env.local.example.ps1` thành `scripts\dev-env.local.ps1` (đã có trong `.gitignore`) để ghi đè `ALUMINUM_SQLITE_PATH`, `ALUMINUM_IMAGE_DIR` hoặc `ALUMINUM_API_PORT`.

## Chạy backend và giao diện

Trong PowerShell, chạy lệnh sau để dùng chung dữ liệu với ứng dụng đã cài.

```powershell
.\scripts\dev-web.ps1
```

Mở `http://127.0.0.1:15001`. Launcher mở Aluminum Manager nếu cần và kiểm tra hồ sơ SQLite trước khi chạy web. Giữ app mở khi nhập liệu trên web. Sau khi mở lại app hoặc chuyển hồ sơ phục hồi, tải lại trang web và đăng nhập lại nếu cần. Lệnh `scripts/dev-frontend.ps1` cũng dùng luồng này.

Khi sửa Java, Spring Boot DevTools tự khởi động lại backend sau khi class được biên dịch. Giữ cửa sổ backend đang chạy, rồi ở cửa sổ PowerShell khác chạy `cd backend; .\mvnw.cmd -q -DskipTests compile`. Không cần đóng/mở lại backend hay chạy toàn bộ test. Lần đầu thêm DevTools cần khởi động backend lại một lần; từ đó thay đổi mã Java chỉ cần biên dịch. Giao diện Vite tự cập nhật khi lưu file frontend.

Ảnh sản phẩm lưu trong thư mục `image` ở gốc dự án khi chạy bằng `dev-backend.ps1` (trên bản đóng gói desktop lưu tại `%APPDATA%\AluminumManagerSqlite\AluminumManager\image`). Sao lưu thư mục này cùng cơ sở dữ liệu (hoặc dùng bản `.ndbak` đã gộp ảnh) để giữ ảnh khi chuyển máy. Có thể đặt `ALUMINUM_IMAGE_DIR` để dùng thư mục khác.

Khi chạy riêng `scripts/dev-backend.ps1` để kiểm thử, backend mặc định lắng nghe `127.0.0.1:8080`. Flyway tự chạy migration lúc khởi động. Khi chạy bằng script dev, tài khoản mới `admin`, `phanphoi`, `xuong` dùng mật khẩu thử nghiệm `123456` và đăng nhập được ngay. Bản đóng gói tạo mật khẩu ngẫu nhiên riêng cho từng tài khoản mới; đọc tệp `first-run-credentials-*.txt` trong `%APPDATA%\AluminumManagerSqlite\AluminumManager\credentials`, đăng nhập, đổi mật khẩu rồi xóa tệp. Nếu đã có tài khoản, backend giữ nguyên mật khẩu và trạng thái. Backup `.ndbak` giữ hash của ba tài khoản trong archive mã hóa để phục hồi vẫn dùng mật khẩu cũ; backup lịch sử cũ hơn vẫn cần mật khẩu lần đầu. Form không tự điền mật khẩu khởi tạo. Các biến cấu hình chính khai báo trong `application.yml`:

- `ALUMINUM_SQLITE_PATH` (đường dẫn tệp SQLite)
- `ALUMINUM_JWT_SECRET` (ít nhất 32 byte) hoặc `ALUMINUM_JWT_SECRET_FILE`
- `ALUMINUM_IMAGE_DIR`

Khóa ký phiên và khóa phục hồi không nằm trong mã React.

## Kiểm thử tự động (SQLite tách biệt)

```powershell
cd backend
.\mvnw.cmd test
```

Toàn bộ unit test và integration test nghiệp vụ, khóa kỳ, độ chính xác thập phân, sao lưu/phục hồi `.ndbak` và nâng cấp Flyway `V48 → V51` đều chạy trên tệp SQLite tạm trong `@TempDir`, không cần cài dịch vụ cơ sở dữ liệu ngoài và không chạm dữ liệu người dùng.

## Quyết toán nhôm xưởng theo năm

### In sổ cuối năm

Chọn kỳ ở **Tổng quan**, mở **Sổ cuối kỳ** bằng tài khoản Xưởng hoặc Phân phối rồi bấm **Tạo bản xem trước**. Mỗi tài khoản vận hành chỉ in sổ của mình. Bản in gồm từng khách và phiếu bán/thu tiền, nợ chi tiết, sổ thu, sổ chi, phiếu nhập/nợ nhà cung cấp, công thợ Xưởng và tồn kho. Bấm **In / Lưu thành PDF** và chọn máy in PDF. Số liệu chưa chốt có nhãn tạm tính.

Khi chốt năm Xưởng, ứng dụng lưu bản số dư nhôm, nợ khách, nợ nhà cung cấp và lãi tại thời điểm chốt. Phân phối chọn tên năm, đặt ngày bắt đầu và ngày kết thúc trong **Kiểm kê & chốt sổ → Chốt năm**, kiểm kê rồi chốt tại đó để có bản số dư tương tự. Sau đó chỉ cần chọn tên năm trên Tổng quan, Báo cáo hoặc Thu chi: ứng dụng hiện ngày bắt đầu/kết thúc đã lưu và lọc đúng kỳ. Kỳ kế tiếp bắt đầu sau ngày chốt; Sổ cuối năm cũng lấy mốc này. Bản chốt dùng để đối chiếu; tồn kho và công nợ tiếp tục theo phiếu gốc sang năm sau. Thu hoặc trả nợ cũ chỉ thay đổi dòng tiền và công nợ, không tính lãi lần hai.

Xưởng ghi phiếu nhập nhôm, phiếu bán thành phẩm đã giao và từng lần bán phế liệu. Phiếu bán xưởng mới không trừ tồn theo ngày. Vào **Quyết toán xưởng** để kiểm kê nhôm nguyên liệu, phế liệu chưa bán, hàng đang làm và thành phẩm chưa bán vào cuối năm. Báo cáo tính hao hụt ước tính và lãi quản trị theo giá trị tồn đầu/cuối năm; trang này cũng có công nợ khách theo tháng/năm. Phân phối tiếp tục quản lý tồn liên tục.

Nguyên liệu cuối năm được cân theo **từng loại nhôm**. Giá trị của mỗi loại lấy từ phiếu nhập xưởng đã xác nhận gần nhất, thiếu số kg thì lấy tiếp phiếu trước; chi tiết phân bổ được lưu khi chốt. Trên phiếu bán xưởng có thể chọn một phiếu nhập làm **giá nhôm tham chiếu** để lọc các phiếu bán theo giá/kg; giá này chỉ dùng để đối chiếu, không trừ kho hay cộng thêm giá vốn vào lãi năm. Admin chỉ dùng Sao lưu và Cài đặt. Phân phối do chủ quản lý, không có nhân viên/chấm công/lương. Cả hai sổ chọn một trong năm khoản chi tại **Thu chi → Lập phiếu chi**: tiền điện, ăn mỗi ngày, nước và bánh kẹo giữa giờ, vật tư máy móc, sửa chữa hoặc thay thế bảo dưỡng. Chi trả phiếu nhập được ghi trên phiếu nhập.

## Giá nhập thay đổi theo ngày
Chuông nhắc kiểm tra giá bán lưu trong trình duyệt. Khi mở ứng dụng, các nhắc thuộc loại nhôm không còn trong database được gỡ tự động; nếu reset dữ liệu khi app đang mở, tải lại trang để đồng bộ.
Vào **Sản phẩm → Loại nhôm → Sửa** để đổi giá nhập theo tấn và giá bán theo kg, tạ, tấn. Khi một trong bốn giá thay đổi, hệ thống lưu cả bộ giá theo ngày sửa. Mở **Lịch sử giá nhập** để xem các mốc và áp dụng lại bộ giá đã lưu đầy đủ.

Phiếu nhập ở hai sổ nhận khối lượng theo kg, tạ hoặc tấn và đơn giá nhập tay. Xưởng có thể tích **Nhập nội bộ từ Phân phối** để xác nhận đồng thời phiếu nhập và phiếu xuất đối ứng.

Các nguồn giá được sử dụng theo nghiệp vụ:

- **Phân phối** quản lý khối lượng tồn liên tục. Giá trị tồn cuối kỳ được phân bổ từ các phiếu nhập mới nhất trở về trước theo số cân thực tế khi quyết toán.
- **Giá nhập chuẩn Phân phối** lấy theo lịch sử có hiệu lực đúng ngày phiếu, lưu trên dòng phiếu để tính lãi gộp ước tính. Phiếu bán Xưởng có giá nhôm tham chiếu riêng.
- Dự án hiện không có thuật toán FIFO. Phép tính bình quân còn trong luồng kho Xưởng phục vụ dữ liệu kho hiện có. Lãi quyết toán dùng công thức theo kỳ và kiểm kê cuối kỳ của từng sổ.

Báo cáo **Chênh lệch giá nhập** đối chiếu giá nhập thực tế với giá chuẩn. Lãi gộp hóa đơn theo giá nhập chuẩn là số ước tính. Các đường báo cáo cũ đọc snapshot giá vốn còn cần đối chiếu trước khi dùng để quyết toán.

Chạy thử luồng này khi backend đang chạy:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\smoke-purchase-price.ps1
```

## Landing page cho khách

App có thêm trang giới thiệu công khai, **không cần đăng nhập**:

- Trong app (chạy local): `http://127.0.0.1:15001/gioi-thieu`
- Khách vào trang này, đọc giới thiệu, điền form **Họ tên + Số điện thoại** (email và nội dung không bắt buộc).
- Thông tin đổ về màn hình **Khách để lại thông tin** trong app để gọi lại. Đánh dấu *Đã gọi* sau khi liên hệ để không gọi trùng.

Trang giới thiệu **không** hiển thị giá nhập, tồn kho, doanh thu, lãi, lương hay cấu hình sao lưu. Nó chỉ lấy tên cửa hàng, địa chỉ, điện thoại và tên các loại nhôm đang bán từ `/api/v1/public/shop-info`.

Chống spam đã bật: trường ẩn cho bot, tối đa 5 lần/IP/ngày, gộp trùng số trong 1 giờ.

Chạy thử luồng này khi backend đang chạy:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\smoke-landing.ps1
```

### Đưa landing page lên Internet

Trang `/gioi-thieu` nằm trong cùng gói frontend với app quản lý. Khi deploy thật, cần:

1. **Biến môi trường khi build frontend**: `VITE_API_BASE_URL=https://api.ten-mien-cua-ban.vn`
2. **Domain của landing page**: `ALUMINUM_CORS_PUBLIC_ORIGINS=https://ten-mien-cua-ban.vn` — chỉ mở cho `/api/v1/public/**`, không mở quyền vào dữ liệu cửa hàng
3. **Bắt buộc đổi** `ALUMINUM_JWT_SECRET` (ít nhất 32 byte, ngẫu nhiên) và mật khẩu admin
4. **Nginx** phục vụ `frontend/dist` và proxy `/api` sang backend, kèm HTTPS
5. Chỉ mở route `/gioi-thieu` ra ngoài. App quản lý (`/`, `/san-pham`, ...) **không** nên mở công khai — nếu cần dùng từ xa, dùng VPN hoặc giới hạn IP.

## Đóng gói desktop

Sau khi cài Rust:

```powershell
cd frontend
npm run tauri dev
```

Tauri dùng cổng loopback 18080 cho giao diện desktop và backend đi kèm. Nếu backend chưa chạy và có file JAR, Tauri tự khởi động Java với tệp SQLite mặc định rồi dừng tiến trình đó khi đóng cửa sổ. Nhật ký nằm ở `%APPDATA%\AluminumManagerSqlite\AluminumManager\backend.log`.
Backend tạo một bản sao lưu sau khoảng 30 giây từ lúc khởi động nếu bản gần nhất đã cách ít nhất 5 phút; sau đó theo lịch đã cấu hình (mặc định 4 giờ) khi ứng dụng còn chạy. Khi desktop đóng bình thường, backend tạo thêm một bản cuối và thử đồng bộ R2 trước khi thoát (chờ tối đa 90 giây). Tắt máy cưỡng bức hoặc ứng dụng lỗi có thể bỏ lỡ bản cuối; kiểm tra `backend.log` và bản trên R2 sau lần mở tiếp theo.
### Sao lưu Cloudflare R2

Admin vào **Sao lưu** để cất khóa phục hồi ở nơi riêng, cấu hình R2 và kiểm tra kết nối. Backup có đuôi `.ndbak`, được nén và mã hóa AES-256-GCM trước khi đồng bộ (tương thích giải mã và phục hồi cả bản `.ndbak` V2 lịch sử vào SQLite). Nếu mất máy, cài ứng dụng trên máy mới, tạo token R2 mới, chọn bản cloud và dùng **Dựng cơ sở dữ liệu từ R2** với khóa phục hồi cũ. Sau khi đối chiếu, bấm **Dùng dữ liệu này** trong ứng dụng desktop để chuyển sang tệp SQLite đã kiểm tra, rồi đăng nhập lại. Restore ghi đè cơ sở dữ liệu đang dùng vẫn khóa. Bản nháp chỉ lưu trên thiết bị không nằm trong backup. Xem [hướng dẫn khôi phục](docs/backup-recovery-guide.md) và [quy trình vận hành bản phục hồi](docs/recovery-runbook.md).

## Kiểm thử đóng gói & cài đặt Windows

Kiểm thử frontend: `cd frontend; node --test tests/*.test.mjs`. Kiểm thử script: `pwsh -File scripts/test-windows-build.ps1` và `pwsh -File scripts/test-recovered-backend.ps1`. Script đóng gói dừng khi Maven/npm/Tauri lỗi hoặc thiếu Cargo. GitHub Actions → **Build Windows installer candidate** chạy thủ công, đợi toàn bộ workflow Verify đạt rồi mới tạo artifact NSIS; không tự phát hành.

Sau khi có artifact, chạy **Test installed Windows candidate** với run ID đóng gói. Trên Windows runner tạm, kịch bản cài và mở ứng dụng SQLite, kiểm tra màn hình đặt mật khẩu lần đầu, gọi API thiết lập mật khẩu rồi đăng nhập, đóng ứng dụng và gỡ cài đặt. Kết quả có tệp JSON và ảnh màn hình đặt mật khẩu.


## Nhập lại sổ giấy

Mở tháng cần nhập, lập phiếu và chọn Ghi từ sổ. Dùng ngày gốc cho phiếu và thanh toán. Thu chi cho nhập tổng tháng khi giấy không lưu từng ngày. Báo cáo → Lãi gộp hóa đơn / tháng xem lãi sau chi phí tạm tính. Xem quy tắc và giới hạn trong [yêu cầu](docs/requirements.md).


Desktop và web dùng chung backend tại `127.0.0.1:18080`, gồm ảnh, lịch sao lưu, khóa phục hồi và cấu hình R2. [Quy trình chuyển dữ liệu](docs/recovery-runbook.md).

Để kiểm thử riêng, dùng `./scripts/dev-web.ps1 -DatabasePath <bản-sao-thử-nghiệm> -ProfilePath <thư-mục-thử-nghiệm>`. Chế độ này chạy web ở cổng 15000 và backend ở 18081. Chỉ dùng bản sao thử nghiệm. Khi bỏ qua `-ProfilePath` trong chế độ này, launcher dùng `backend/target/windows-web-r2-profile`.
