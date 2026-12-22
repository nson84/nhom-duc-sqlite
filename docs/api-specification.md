# API hiện tại

Prefix `/api/v1`. Mọi phản hồi có `success`. Lỗi có `code` và `message`.

`POST /attendance/{id}/overtime` và `PUT /overtime/{id}` nhận `overtimeHours`, `approved`, `notes` và `hourlyRate` tùy chọn (đồng theo đơn vị đã chọn, không âm). Bỏ trống `hourlyRate` dùng mức cấu hình hiệu lực theo ngày công; response trả `hourlyRateSnapshot` và `amount` đã lưu.

Hai API tăng ca nhận thêm `payUnit: HOUR | SESSION` (thiếu thì mặc định HOUR). Với SESSION, gửi `overtimeHours: 1` để qua kiểm tra đầu vào; hệ thống lưu 0 giờ và tính đúng một mức tiền buổi. `hourlyRate` là đơn giá theo đơn vị đã chọn. API thêm nhân viên và mức công nhận `initialOvertimeSessionRate` hoặc `overtimeSessionRate`; response mức công trả `overtimeSessionRate`. Dữ liệu tăng ca trả `payUnit`.

| Method | Đường dẫn | Ghi chú |
| --- | --- | --- |
| POST | `/auth/login` | Công khai |
| POST | `/auth/logout` | Thu hồi phiên trong bộ nhớ |
| GET | `/auth/me` | Tài khoản hiện tại |
| PUT | `/auth/password` | Xác nhận mật khẩu hiện tại hoặc đổi mật khẩu, trả phiên mới; chấp nhận mật khẩu mới trùng mật khẩu hiện tại |
| GET | `/system/ready` | Công khai, trả 503 trong lúc khởi tạo và trả thông tin sẵn sàng khi database dùng được |
| POST | `/system/desktop-backup/{startup\|shutdown}` | Desktop nội bộ: loopback và mã ngẫu nhiên riêng của backend, tạo bản backup khi mở/đóng app |
| GET | `/settings` | Cấu hình cửa hàng và lịch sao lưu |
| PUT | `/settings` | Cập nhật cấu hình |
| GET | `/bank-accounts` | Danh sách tài khoản QR nhận tiền (nhiều TK; có ảnh thẻ) |
| GET | `/bank-accounts/default` | Tài khoản QR mặc định |
| POST | `/bank-accounts` | Thêm tài khoản QR |
| PUT | `/bank-accounts/{id}` | Sửa tài khoản / ảnh QR |
| POST | `/bank-accounts/{id}/default` | Đặt mặc định |
| DELETE | `/bank-accounts/{id}` | Xóa tài khoản QR |
| GET | `/dashboard/summary?from&to` | Doanh thu, tiền thu, lãi gộp, chi phí, tồn, tiền công, kg nhập và kg giao. Trả thêm `externalPurchaseAmount`, `internalTransferAmount` và `purchaseAfterInternalTransfer` (riêng Phân phối) |
| GET | `/dashboard/distribution-year-report?year` | Quyết toán kỳ Phân phối. `actualCashCollected` là tiền thực thu bán hàng và phế liệu theo ngày giao dịch. `shrinkageKg` là khối lượng hao hụt thuần từ các điều chỉnh kiểm kê trong khoảng báo cáo. |
| POST | `/dashboard/distribution-close?from&to&annual=true&year=2026` | Chốt năm Phân phối từ số kiểm kê đã lưu. `year` là tên kỳ. Kỳ liền sau bắt đầu ngày tiếp theo. |
| POST | `/dashboard/distribution-close/reconcile?from&to&year=2026` | Nhận `{ items }` theo cấu trúc dòng kiểm kê của `/stock-balances/count` và lưu cùng giao dịch chốt kỳ Phân phối. |
| GET | `/dashboard/year-end?year` | Bản số dư chốt năm theo sổ đang chọn; `data: null` nếu chưa chốt. Gồm `periodFrom`, `periodTo`, `inventoryKg`, `inventoryValue`, `customerDebt`, `supplierDebt`, `profit`, `closedAt` |
| GET | `/dashboard/year-periods` | Danh sách kỳ đã lưu của sổ hiện tại theo thứ tự ngày bắt đầu. Trả cùng cấu trúc với `/dashboard/year-period`. `year` là mã tra cứu nội bộ. |
| POST | `/dashboard/year-reopen?year` | Mở lại bản chốt năm của sổ đang đăng nhập để sửa kiểm kê. Từ chối nếu có bản chốt phụ thuộc hoặc kho Phân phối đã biến động sau ngày chốt. |
| GET | `/reports/annual-book?year&shopCode` | Dữ liệu sổ cuối năm: khách, phiếu bán/nhập, thanh toán, thu chi, công thợ, tồn kho. `customers[].payments` của Xưởng liệt kê ngày và số tiền thực thu từng lần từ đầu kỳ đến lúc in. `transfersOut`/`transferItems` chứa phiếu xuất nội bộ Phân phối trong kỳ; `purchases` của Xưởng gồm phiếu nhập nội bộ trước kỳ để đối chiếu. Xưởng/Phân phối chỉ xem sổ của mình; Admin bị từ chối. |
| GET | `/stock-movements?productId` | Nhận thêm cặp `from`, `to` theo ngày. Trả toàn bộ biến động trong khoảng đã chọn hoặc tối đa 500 dòng gần nhất nếu bỏ cả hai. |
| GET | `/dashboard/charts?from&to` | Theo ngày, múi giờ Việt Nam, `to` tính đến hết ngày |

## Landing page công khai (khách xem, để lại thông tin)

Các endpoint `/public/**` không cần đăng nhập và chỉ trả thông tin giới thiệu hoặc nhận form. `/auth/login` và `/system/ready` cũng công khai.

| Method | Đường dẫn | Ghi chú |
| --- | --- | --- |
| GET | `/public/shop-info` | Tên cửa hàng, địa chỉ, điện thoại, danh mục đang bán |
| POST | `/public/leads` | Khách gửi form liên hệ |
| GET | `/leads?status&q` | **Cần đăng nhập.** Danh sách khách để lại thông tin |
| GET | `/leads/summary` | **Cần đăng nhập.** Số khách mới / đã gọi / đã xử lý / hôm nay |
| PUT | `/leads/{id}` | **Cần đăng nhập.** Cập nhật trạng thái và ghi chú nội bộ |

Quy tắc chống spam đã bật:

- Trường ẩn `website` (honeypot): bot điền vào thì bản ghi bị loại nhưng vẫn trả "thành công" để bot không biết.
- Tối đa 5 lần gửi cho mỗi IP mỗi ngày.
- Cùng số điện thoại trong 1 giờ thì cập nhật đơn cũ, không tạo rác.
- Số điện thoại phải khớp `^(0|\+84)[0-9]{8,10}$`.

Chạy thử: `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\smoke-landing.ps1`

Với truy vấn đọc Thu chi và Báo cáo, ngày kết thúc được hiểu là trước 00:00 ngày kế tiếp. Có thể truy vấn kỳ đang mở kéo dài quá 400 ngày.

## Giá nhập theo ngày và chi phí chuẩn

Giá nhập tham khảo được quản lý theo loại nhôm (`category_purchase_prices`) và khoảng hiệu lực, tách khỏi giá thực tế trên phiếu nhập.

| Method | Đường dẫn | Ghi chú |
| --- | --- | --- |
| GET | `/reports/sales-by-product`, `/reports/inventory` | Trả từng cặp sản phẩm và loại nhôm. Bộ lọc loại dùng loại trên dòng phiếu bán hoặc dòng tồn kho. |
| GET | `/categories` | Loại nhôm + giá nhập/bán (kg, tạ, tấn); trường giá m² cũ chỉ giữ để đọc dữ liệu lịch sử |
| POST / PUT | `/categories` / `/categories/{id}` | Tạo/sửa loại kèm giá. Khi sửa, bỏ `referencePurchasePrice` để giữ lịch sử giá nhập hiện có. |
| GET/POST | `/categories/{id}/purchase-prices` | Lịch sử giá nhập loại (`pricePerBase` = đ/kg). Dòng lưu từ form loại nhôm có thêm `sellingPriceKg`, `sellingPriceTa`, `sellingPriceTon`. Mốc ID mới nhất áp dụng nếu trùng ngày. |
| POST | `/categories/{id}/purchase-prices/{priceId}/apply` | Áp dụng lại một bộ giá đủ dữ liệu của chính loại nhôm đó kể từ hôm nay. Trả lịch sử cập nhật. |
| GET/POST | `/customers` | Sổ khách theo shop; Admin `?scope=all` xem gộp |
| GET/PUT | `/customers/{id}` | Chi tiết / sửa khách; GET trả `totalSales`, `receivedAmount`, `outstandingDebt`, `deliveredKg` |
| GET | `/customers/{id}/documents` | Hóa đơn bán của khách (`paymentStatus`, `OPEN` = còn nợ) |
| POST | `/stock-documents/payments/batch` | Ghi thu nợ các phiếu bán ngoài của một khách. Body gồm `customerId`, `paymentDate`, `paymentMethod`, `collectedBy`, `receiptId` (UUID), `invoices[{documentId, amount, expectedDebt?, discountAmount?}]` (tối đa 500), và tùy chọn `paidBy`, `note`. Phân phối gửi `expectedDebt` khi thu một phần hoặc có giảm nợ. `amount` là thực thu, `discountAmount` là khoản giảm nợ theo phiếu, tính bằng đồng nguyên. |
| POST | `/stock-documents/payments/multiple` | Ghi nhận cùng lúc 1–30 lần thu của một khách Phân phối. Body gồm `payments`, mỗi phần tử có cấu trúc như yêu cầu `payments/batch` và UUID riêng. `advanceAmount` là phần tiền thực thu ghi vào số dư trả trước, có thể gửi với `invoices: []` nếu toàn bộ khoản thu là tiền trả trước. Kết quả phân bổ trả về theo ngày thực nhận, giữ thứ tự nhập với khoản cùng ngày. |
| PUT | `/stock-documents/customer-payments/{customerId}/{paymentId}/date` | Phân phối đổi ngày thực nhận của dòng lịch sử thu. Body gồm `previousDate` và `date`. Các khoản phân bổ thuộc cùng lần thu ở ngày cũ và các dòng Thu chi được cập nhật trong một giao dịch. |
| PUT | `/stock-documents/customer-payments/{customerId}/{paymentId}` | Sửa lần thu Phân phối theo ngày cũ, ngày mới, phương thức, người trả, người nhận và ghi chú. Số tiền chỉ sửa được trên lần thu gắn một hóa đơn và không có tiền trả trước. |
| POST | `/stock-documents/customer-payments/{customerId}/{paymentId}/void?previousDate=YYYY-MM-DD` | Phân phối hủy cả lần thu, gỡ các khoản phân bổ và tính lại trạng thái công nợ trong một giao dịch. Sổ Thu chi giữ giao dịch ở trạng thái đã hủy. |
| GET/POST | `/customers/{id}/reminders` | Lịch nhắc nợ |
| GET | `/customers/due-reminders` | Nhắc đến hạn chưa xong |
| PUT | `/stock-documents/{id}/customer` | Gắn / gỡ `customerId` trên phiếu bán |
| GET | `/stock-documents/delivered-by-category` | Kg đã giao theo loại từ phiếu bán đã xác nhận; lọc `from`, `to`, `categoryId`, `customerIds` (danh sách ID phân cách dấu phẩy), `scope=all` cho Admin |
| GET | `/dashboard/month-status` | Nhận `month=YYYY-MM` và kỳ đang chọn qua `workingYear`. Nếu gửi `date` thì lấy kỳ chứa ngày thực tế. Trả `NOT_OPEN`, `OPEN` hoặc `CLOSED`. |
| POST | `/dashboard/month-open` | Nhận `year`, `month`; mở tháng đầu hoặc tháng kế tiếp sau khi tháng trước đã khóa. Tháng còn mở thuộc kỳ đã chốt không chặn kỳ mới. |
| POST | `/dashboard/month-close` | Nhận `year`, `month`; khóa tháng đã mở sau khi hết tháng (Xưởng cần chốt kỳ công trước) |
| POST | `/dashboard/month-reopen` | Nhận `year`, `month=YYYY-MM`; mở lại tháng đã khóa của sổ đăng nhập nếu không có bản chốt liên quan |
| GET | `/products` | SP: mã, tên, ảnh, trạng thái, tổng tồn gộp |
| POST / PUT | `/products` / `/products/{id}` | Chỉ mã/tên/ảnh/trạng thái; đơn vị kg/tạ/tấn tự tạo |
| POST/PUT | stock documents items | Bắt buộc `categoryId`; phiếu bán xưởng nhận kg/tạ/tấn, lưu `quantityBase` là kg nhôm thành phẩm |
| GET | `/reports/price-variance?from&to&categoryId` | Chênh lệch giá nhập thực tế so với giá nhập chuẩn. Giao diện báo cáo hiện tại không gọi API này. |

Quy tắc bắt buộc:

- Dòng phiếu phân phối lưu giá vốn thực tế và giá nhập chuẩn theo ngày. Phiếu bán Xưởng tự gắn dòng nhập hợp lệ gần nhất của cùng loại tính đến thời điểm bán làm giá tham chiếu.
- Mốc giá đã dùng trên phiếu thì không sửa; đổi giá sẽ mở mốc mới. Nhờ vậy sửa giá hôm nay không làm lệch lãi của phiếu đã xác nhận.
- Không ghi mốc giá có ngày hiệu lực trước mốc sớm nhất. Ngày nằm trước mọi mốc thì dòng phiếu không có giá chuẩn, và báo cáo trả `standardCostComplete = false`.
- Phân phối vẫn dùng giá vốn bình quân gia quyền (`InventoryMath`). Xưởng dùng báo cáo kiểm kê năm; phiếu bán xưởng mới không có giá vốn từng phiếu.

## Quyết toán xưởng

| Method | Đường dẫn | Ghi chú |
| --- | --- | --- |
| GET | `/factory/years/{year}/report` | Khối lượng, hao hụt, doanh thu, chi phí nhôm và lãi năm. Chỉ cộng phiếu nhập và bán thành phẩm có ngày thuộc kỳ, kể cả kỳ đầu tiên. `customerReceivable` cộng số dư phải thu từng khách đến mốc báo cáo theo sổ Xưởng. `estimatedLossValue` định giá kg hao hụt theo giá bình quân của tồn đầu kỳ và hàng nhập trong kỳ. Lãi và hao hụt `null` nếu chưa kiểm kê. Kỳ đã chốt trả lãi từ bản chốt nếu có. |
| GET/PUT | `/factory/years/{year}/count` | Xem/lưu tổng kiểm kê cùng `periodFrom`, `periodTo`; đầu kỳ lấy số cuối kỳ trước khi có |
| GET/PUT | `/factory/years/{year}/raw-counts` | Xem/lưu kg nguyên liệu theo loại và các lớp phiếu nhập gần nhất. Mỗi dòng có `openingKg` từ kiểm kê trước và `purchasedKg`, `deliveredKg` chỉ trong kỳ. Báo lỗi nếu lịch sử nhập không đủ để định giá. |
| GET | `/factory/purchase-costs` | Các dòng nhập xưởng đã xác nhận và chưa đảo, dùng làm lựa chọn giá tham chiếu |
| GET | `/factory/years/{year}/sale-costs?categoryId&costPerKg` | Lọc phiếu bán theo loại và giá tham chiếu, cộng kg và tiền |
| PUT | `/factory/sale-items/{itemId}/purchase-reference` | Gắn dòng nhập cùng loại, trước ngày bán cho dòng bán xưởng chưa thuộc năm đã chốt; body `{ "purchaseItemId": ... }` |
| POST | `/factory/years/{year}/close` | Chốt kỳ đã kết thúc, khóa phiếu có ngày thuộc kỳ |
| GET | `/factory/years/{year}/scrap-sales` | Phiếu phế liệu của năm |
| POST | `/factory/scrap-sales` | Bán phế liệu, ghi kg và tiền; không trừ tồn thường xuyên |
| POST | `/factory/scrap-sales/{id}/payments` | Ghi thu một phần hoặc đủ; tạo phiếu thu trong sổ thu chi |
| POST | `/factory/scrap-sales/{id}/void` | Hủy phiếu chưa thu tiền |
| GET | `/factory/customers/{id}/years/{year}` | Kg thành phẩm và từng dòng phiếu đã giao của khách |
| GET | `/factory/years/{year}/settlement?month=1..12&monthYear=2027` | Công nợ tháng giao với kỳ đã chọn; bỏ `month` để lấy cả kỳ. `monthYear` dùng cho kỳ đi qua năm dương lịch. `supplier` gồm `openingDebt`, `purchases`, `payments`, `closingDebt`. |

Mục lục [feature.md](feature.md) dẫn tới tài liệu từng module và màn hình. Quyết toán công nợ được tính theo dữ liệu tại lúc xem; dữ liệu nhập lùi ngày có thể thay đổi kết quả.

# Kỳ xem theo tên năm

`GET /api/v1/dashboard/year-period?year=2025` trả `{ year, periodName, periodFrom, periodTo, closed, started, endSaved }` theo cửa hàng hiện tại. Kỳ chưa bắt đầu có `started=false`; kỳ đang làm việc chưa lưu ngày kết thúc dùng ngày hiện tại làm mốc cuối tạm. Mốc đã chốt là cố định. Tổng quan, báo cáo và thu chi dùng hai mốc này để lọc dữ liệu.

`POST /api/v1/dashboard/year-period/start?year=2025&from=2025-01-29&name=Ky%202025-2026` lưu ngày bắt đầu và tên kỳ cho sổ hiện tại. `POST /api/v1/dashboard/year-period?year=2025&from=2025-01-29&to=2026-02-16` lưu ngày kết thúc dự kiến sau khi đã bắt đầu. Chốt năm là bước riêng, yêu cầu cả hai mốc đã lưu. Kỳ đã chốt không sửa được; khoảng tối đa 400 ngày và kỳ sau phải liền kề kỳ trước đã chốt.
## Sao lưu mã hóa và Cloudflare R2 (Admin)

| Method | API | Hành vi |
|---|---|---|
| GET/PUT | `/backups/settings` | Lịch backup, thêm `frequencyHours` (1, 2, 4, 8, 24); mặc định 4 giờ |
| POST | `/backups` | Tạo `.ndbak` nén GZIP và mã hóa AES-256-GCM, dọn bản trên máy vượt giới hạn 50 sau khi xác minh, rồi bắt đầu đồng bộ nền. Nhật ký bản đã dọn có trạng thái `PRUNED`. |
| POST | `/backups/{id}/verify` | Kiểm tra SHA-256 và giải mã bản local |
| POST | `/backups/{id}/prepare` | Dựng database khôi phục thử, không thay dữ liệu hiện hành |
| POST | `/backups/blank/prepare` | Admin gửi `{"confirmed":true}` để tạo và xác minh bản sao bảo vệ cục bộ, rồi dựng SQLite trống. Trả `prepared` và `protectionPath` để desktop thực hiện chuyển |
| GET/PUT | `/backups/cloud` | Xem/lưu R2 endpoint, bucket, Access Key ID; Secret Access Key chỉ nhận khi ghi |
| POST | `/backups/cloud/test` | Kiểm tra kết nối R2 |
| GET | `/backups/cloud/status`, `/backups/cloud/objects` | Trạng thái trả `dailyRetention=true`, `retentionLimit=50` ngày có bản sao, `pending` đếm bản mới nhất mỗi ngày còn chờ tải và `latestKey` theo thời điểm tạo. Danh sách object phản ánh các tệp .ndbak thực tế trên R2. |
| POST | `/backups/cloud/sync` | Đồng bộ bản mới nhất mỗi ngày theo giờ Việt Nam, tối đa 50 ngày có bản sao. Dọn các bản trùng ngày và quá giới hạn cùng manifest sau khi tải và kiểm tra thành công. Trả số archive mới đã tải. |
| POST | `/backups/cloud/download?key=...` | Tải archive từ R2 về máy, kiểm tra checksum |
| POST | `/backups/cloud/verify`, `/backups/cloud/prepare` | Body `{key,recoveryKey}`; kiểm tra hoặc dựng database thử từ cloud |
| GET | `/backups/recovery-key` | Xuất khóa phục hồi để cất ngoài máy |
| POST | `/backups/recovery-key/import` | Body `{value}`; nhập khóa trên máy mới, từ chối ghi đè khóa khác |
| POST | `/backups/{id}/restore` | Tiếp tục trả 503; chưa cho ghi đè database hoạt động |

GET /api/v1/dashboard/monthly-book?year=...&month=YYYY-MM đọc số liệu hoặc bản chốt. POST cùng đường dẫn với year, month, counts lưu bản chốt bất biến theo shop/tháng. counts gồm categoryId, rawKg, scrapKg.

categoryFlows của Xưởng gồm categoryId, openingKg, purchasedKg và deliveredKg. Hai số phát sinh lọc theo giao của tháng và kỳ. Bản chốt cũ có thể thiếu trường này.

## Bổ sung 19/11/2026

POST /api/v1/payroll/periods/{id}/details/{detailId}/advances: ghi ứng lương có date, amount, note, idempotencyKey. Chỉ kỳ lương và tháng đang mở; ngày ứng phải thuộc tháng lương và kỳ làm việc. Khoản ứng ghi chi PAYROLL_ADVANCE, trừ tiền còn lĩnh.

## Tồn đầu kỳ theo loại

GET /api/v1/dashboard/opening-inventory?year=2026&month=2026-03 (month tùy chọn). Chỉ role vận hành, theo shop hiện tại. Trả from, sourceTo, source MONTH/YEAR, available, rows(categoryId, category, rawKg, scrapKg), totalRawKg, totalScrapKg, message. Không có nguồn chốt liền trước thì available=false; không tự chia tổng tồn. scrapKg/totalScrapKg của nguồn YEAR là null vì kiểm kê vụn năm chưa tách loại. Endpoint chỉ đọc, không tạo phiếu hoặc biến động kho.

POST /dashboard/monthly-book: rawKg phải có; scrapKg có thể null/không gửi và được tạm ghi0. openingValue không bắt buộc, backend tự lấy nguồn đã lưu; frontend không gửi tiền. Thiếu giá trị đầu kỳ vẫn chốt kg được, profit=null. Định giá vụn và kiểm kê khi chốt năm vẫn thực hiện riêng.

## Bổ sung 20/11/2026

GET /api/v1/system/ready giữ application/status/database/schemaVersion/version/revision và trả `databaseEngine="sqlite"` cùng `databaseName` từ `pragma_database_list`. Desktop dùng tên này để xác nhận chuyển cơ sở dữ liệu SQLite; API không trả thông tin xác thực.

POST /api/v1/backups/{id}/prepare (không cần body) và POST /api/v1/backups/cloud/prepare (`{ key, recoveryKey }`) trả `databaseName`, `sqlStatements`, `imagesVerified`, `imageDirectory`, `profilePath` sau khi dựng và xác minh tệp SQLite riêng (`aluminum_restore_*.sqlite`). Quyền Admin giữ nguyên; restore trực tiếp vẫn trả 503. Lệnh Tauri `activate_recovery(profilePath, recoveryKey)`, `rollback_recovery`, `recovery_status` phục vụ chuyển/quay lại trong desktop, không mở thành HTTP API. Quy trình: recovery-runbook.md.


## Chuyển sổ giấy

- Chi tiết chứng từ trả `paperSource` và `items[].enteredCostPerKg`. Phiếu nhập/bán ngoài luôn lưu `paperSource = true` kể cả khi client cũ gửi giá trị khác.
- PUT /api/v1/stock-documents/{id}/payments/{paymentId}/date nhận date dạng YYYY-MM-DD, trả phiếu đã cập nhật.
- POST /api/v1/stock-documents/{id}/payments nhận `confirmLockedCarryoverMonth` để ghi khoản thanh toán phiếu nợ chuyển kỳ trong tháng đã khóa. Màn Công nợ chỉ gửi `workingMonth` theo ngày thanh toán. Khi thiếu `workingYear`, backend dùng kỳ theo ngày thanh toán. Kỳ thanh toán phải còn mở và phiếu gốc phải lập trước ngày đầu kỳ với xác nhận qua khóa tháng.
- GET /api/v1/reports/carryover-debt trả `remainingDebt` tại cuối kỳ, `currentDebt` theo toàn bộ các khoản đã ghi và `payments` gồm lịch sử trước, trong và sau kỳ.
- API ghi và sửa ngày thanh toán từ chối ngày trước ngày lập phiếu. API sửa phiếu từ chối dời ngày lập qua ngày đã thanh toán.
- Finance transaction request và response có monthlySummary. transactionDate dùng mốc phân kỳ khi monthlySummary là true.
- GET /api/v1/reports/monthly-margins?from=YYYY-MM-DD&to=YYYY-MM-DD trả month, grossProfit, operatingCost, payrollCost, profitAfterExpenses. Lãi null khi thiếu giá vốn. Bản in năm trả monthlySummary trên các dòng thu chi.

POST /api/v1/dashboard/monthly-book/reconcile nhận year, month và items gồm productId, categoryId, countedQuantityKg, scrapKg tùy chọn. Phân phối dùng được với tháng đang mở hoặc đã khóa trong kỳ năm chưa chốt, miễn kho chưa có biến động sau ngày cuối tháng. Trả bản chốt tháng sau khi cập nhật kho trong cùng giao dịch. POST /api/v1/stock-balances/count cũng cho phép kiểm kê trong cả tháng đang mở và tháng đã khóa khi kỳ năm chưa chốt và kho chưa có biến động sau ngày kiểm kê.


DELETE /api/v1/dashboard/year-period?year=2025&from=2026-02-22 trả trạng thái kỳ sau khi xóa thiết lập. Chỉ Xưởng và Phân phối trong sổ tương ứng. Kỳ đã sử dụng hoặc ngày bắt đầu đã đổi trả lỗi kiểm tra.


Lưu ngày kết thúc dự kiến từ chối khi mốc mới loại tháng đã mở hoặc chứng từ, thu chi trong kỳ.


POST /api/v1/system/desktop-backup/dev-handoff-check và /dev-handoff chỉ gọi từ desktop qua loopback với X-Desktop-Backup-Token. Lệnh check trả imageDirectory. Lệnh bàn giao sao lưu thành công trước khi yêu cầu JVM dừng.


GET /api/v1/stock-documents?filter=internal-history và GET /api/v1/stock-documents/{id}?internalHistory=true cho Xưởng tra phiếu nhập nội bộ ngoài bộ lọc kỳ. Quyền ghi và số liệu kỳ giữ nguyên.

POST /api/v1/stock-documents/common-aluminum khởi tạo danh mục Nhôm chung nếu thiếu. Dòng chứng từ có pricingBasis tùy chọn: KG, TA, TON để tính theo đơn vị giá; LINE áp dụng giá trọn từng dòng của phiếu bán Xưởng. Phiếu bán theo cân gửi cùng đơn vị giá và mức giá cho các dòng. Phiếu cũ thiếu trường dùng đơn giá theo đơn vị đã ghi.

POST /api/v1/stock-documents?confirm=true và PUT /api/v1/stock-documents/{id}?confirm=true hỗ trợ phiếu nhập Xưởng với internal=true. Nếu tháng bên Phân phối đang mở và đủ tồn, API xác nhận cả hai phiếu trong cùng giao dịch.


PUT /api/v1/finance/transactions/{id} dùng các trường của yêu cầu lập phiếu chi. Chỉ sửa khoản EXPENSE, MANUAL, CONFIRMED của sổ hiện tại, ngoài PAYROLL. Ngày gốc và ngày mới phải thuộc tháng mở chưa chốt sổ.

POST /api/v1/holidays cho phép tạo lịch ngày lễ tương lai trong kỳ đang làm việc khi không ghi mức công, thưởng hay người đã nhận. PUT ghi thưởng giữ kiểm tra mở tháng và kỳ công.

GET /api/v1/stock-documents lấy giao giữa from/to và kỳ đã chọn cho danh sách thường. GET /api/v1/dashboard/monthly-book trả stockAtClose và reconciliationBlock cho bản xem trước Phân phối. GET /api/v1/reports/inventory trả inventoryValue cuối khoảng ngày cho Phân phối, null nếu không đủ lớp giá.

Phiếu nhập nhà cung cấp nhận và trả trường freightAmount. Xác nhận phiếu có cước dương tạo một giao dịch chi phí hoạt động cùng ngày với reference_type STOCK_DOCUMENT và reference_id là ID phiếu nhập. Sửa và đảo phiếu đồng bộ khoản chi.

GET /api/v1/suppliers trả danh mục và số công nợ toàn lịch sử. Phân phối có thể gửi `from` và `to` để giới hạn theo ngày phiếu nhập, gồm cả hai mốc. GET /suppliers/{id} trả hồ sơ và phiếu nhập đã xác nhận. POST /suppliers nhận name, phone, note và documentId tùy chọn. GET /suppliers/unlinked liệt kê phiếu cũ chưa gắn. PUT /suppliers/{id}/documents nhận documentId để gắn phiếu. GET /stock-documents/{id}?supplierHistory=true đọc phiếu của nhà cung cấp cùng cửa hàng qua các kỳ.

PUT /api/v1/suppliers/{id} cập nhật tên, số điện thoại và ghi chú của hồ sơ. GET /api/v1/suppliers/{id} trả quantityKg cho từng phiếu.

Phiếu nhập hỗ trợ pricingBasis LINE. Khi gửi yêu cầu, unitPrice của dòng LINE là thành tiền hàng. Khi đọc lại, lineTotal là thành tiền gốc và unitPrice là giá mỗi kg đã làm tròn 4 chữ số thập phân. Cước vận chuyển được gửi riêng.

Giao dịch Thu chi nhận và trả paperSource để phân biệt theo ngày thực chi với theo ngày từ sổ giấy. monthlySummary xác định khoản tổng tháng.

**POST /api/v1/stock-documents/monthly-sales** nhận `{ documents: DocumentRequest[] }` (1–500 dòng). Tất cả là phiếu bán ngoài cùng khách hàng và tháng giao. Trả về danh sách phiếu đã lưu trong một giao dịch.

**POST /api/v1/stock-documents/monthly-purchases** nhận `{ documents: DocumentRequest[] }` (1–500 phiếu nhập cùng tháng). Phiếu nhập lưu nháp, dùng ngày, các dòng khối lượng và cước riêng. API lưu cả đợt trong một giao dịch.

Kiểm kê Xưởng theo kỳ và chốt sổ tháng hỗ trợ trường đơn giá nhập tay `unitPricePerKg` trên dòng kiểm kê.

Xác nhận nhiều phiếu bán nháp qua `POST /api/v1/stock-documents/sales/confirm-batch`, gửi `{ids: number[]}` tối đa 500 mã và nhận số phiếu được xác nhận.

Xưởng và Phân phối xác nhận nhiều phiếu nhập nháp qua `POST /api/v1/stock-documents/purchases/confirm-batch` với cùng cấu trúc. Cả đợt được xác nhận trong một giao dịch và từng phiếu phải thuộc tháng làm việc đang mở.

`POST /api/v1/suppliers/{id}/payments` dành cho Phân phối. Nhận `paymentId` (UUID), `paymentDate` (ngày thực trả), `amount`, `paymentMethod`, `paidBy`, `receivedBy`, `note` tùy chọn và `targets` gồm tối đa 500 cặp `documentId` với `debt` đã xem trước. Trả số tiền đã ghi cùng chi tiết phân bổ; trả lại kết quả trước nếu gửi lại cùng mã. Dư nợ thay đổi hoặc vượt tổng nợ sẽ chặn cả lần trả. `GET /api/v1/suppliers/{id}` trả thêm `payments` với lịch sử đã gom theo lần trả.

`PUT /api/v1/suppliers/{id}/payments/{paymentId}/participants` nhận `paidBy` và `receivedBy` để bổ sung tên cho lần trả chung còn thiếu. Chỉ cập nhật diễn giải, giữ nguyên ngày, số tiền, phương thức và các phiếu được phân bổ.

Khi ghi trả nợ Phân phối, `amount` là tiền thực trả và `discountAmount` là tiền nhà cung cấp giảm tùy chọn, tính bằng đồng. Tổng hai khoản không vượt dư nợ các phiếu đã chọn. Lịch sử trả về `discountAmount` cho lần trả và từng phân bổ.

`PUT /api/v1/suppliers/{id}/payments/{paymentId}/date` dùng `paymentId` từ lịch sử trả nợ Phân phối, nhận `previousDate` và `date` dạng `YYYY-MM-DD`. Cập nhật ngày của mọi dòng chi thuộc lần trả trong cùng giao dịch, giữ nguyên số tiền và phân bổ. Trả lỗi nếu ngày đã được sửa sang ngày khác kể từ khi mở form, chưa mở tháng, đã chốt sổ tháng hoặc đã chốt kỳ. Ngày mới từ ngày nhập muộn nhất đến hôm nay.

`GET /api/v1/stock-documents` nhận `completeRange=true` để trả đủ phiếu bán của sổ đang chọn trong `workingYear` và phạm vi `from` đến `to` nếu được truyền. Bộ lọc thùng rác và các danh sách mặc định vẫn giới hạn 500 kết quả.

Danh sách chứng từ kho trả thêm `quantityKg` cho tổng khối lượng thực của mỗi phiếu.

GET /api/v1/customers/{id}/paper-ledger?to=YYYY-MM-DD trả lịch sử đến ngày. POST cùng đường dẫn ghi PENDING, OPEN, EDIT hoặc DELETE với date, amount, paperDate, receiptId, note và lastId để phát hiện cập nhật trùng.

GET /api/v1/customers/{id}/settlement-balance nhận from, to, excludeCode tùy chọn khi sửa. POST/PUT receipts nhận discount (đồng), settlementFrom và settlementTo. amount luôn là thực thu.
Mỗi dòng phiếu kho hỗ trợ lineNote tối đa 500 ký tự. Phiếu bán dùng notes cho ghi chú giao nhận và discountAmount cho giảm giá cả phiếu.
GET và POST /api/v1/customers/{id}/service-charges xem và ghi phí dịch vụ. POST nhận requestId, date, amount và description.

Xưởng dùng GET /api/v1/stock-balances/buyback để đọc lô và POST /api/v1/stock-balances/buyback/{id}/opening với {kg} để ghi số thực còn một lần cho lô lịch sử. Dòng nhập có buyback. Dòng bán có buybackLotId, buybackKg và materialKg tùy chọn.
Mỗi lô trả thêm `documentId`, `product` và `amount` là thành tiền gốc của dòng mua lại. `cost` là đơn giá quy về đ/kg.

GET /api/v1/stock-documents với type=PURCHASE hỗ trợ purchaseSource=customer hoặc purchaseSource=standard. Kết quả danh sách có cờ buyback. Chi tiết có offsetAmount là số tiền bù trừ còn hiệu lực.

POST /api/v1/stock-documents/sales/workshop-draft-batch nhận `{documents: DocumentRequest[]}` gồm tối đa 500 phiếu bán Xưởng. Phiếu phải có khách đã gắn, cùng ngày giao và dùng giá chung đ/kg trong từng phiếu. Mỗi khóa chống ghi trùng bắt đầu bằng `workshop-sale:`. Kết quả trả các phiếu đã lưu trong cùng giao dịch. Dùng `sales/confirm-batch` để xác nhận các mã định danh phiếu nháp đã chọn.

GET /api/v1/customers/{id}/debt-statement nhận from và to. API trả số dư, chi tiết sản phẩm và các khoản thu/điều chỉnh cho bản in trong cùng giao dịch đọc. Với Phân phối, trả phiếu bán ngoài đã xác nhận, kể cả đã thanh toán, và lần thực thu theo ngày nhận, gồm cả ứng trước. Số dư đầu kỳ cộng bán hàng và trừ thực thu, giảm nợ trước ngày bắt đầu.

`GET /api/v1/customers/debt-export-customers` trả mã, tên và điện thoại của mọi khách thuộc sổ hiện tại. Nút xuất ZIP dùng số dư của từng bảng kê để lọc khách còn nợ và tạo PDF trong trình duyệt.

Khách Xưởng trong GET /api/v1/reports/annual-book có receivedNow và currentDebt lấy từ sổ khách, cùng receipts và closingDebt tại ngày chốt kỳ.
Phiếu nhập trong `purchases` trả thêm `supplierId` và `supplierName` để nhóm theo hồ sơ nhà cung cấp. Với Xưởng, `paidAsOf` gồm tiền đã trả, giảm nợ và bù trừ còn hiệu lực tại mốc kết thúc kỳ.
Các khoản trong `receipts` của Sổ cuối năm trả thêm `receiptReceiver` để in người thu.
Các khoản chi trả nhà cung cấp trong `expenses` trả `receiptPayer` khi có lưu tên người trả.
