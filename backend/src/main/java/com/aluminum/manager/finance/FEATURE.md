# Thu chi và báo cáo

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

`GET /api/v1/reports/carryover-debt?year=...` chỉ lấy phiếu ngoài đã xác nhận trước ngày đầu kỳ và còn nợ tại mốc đó. Trả lịch sử thanh toán đầy đủ và `currentDebt` bên cạnh các tổng đúng mốc kỳ. Báo cáo chỉ đọc.

## Chức năng hiện có

`FinanceService` ghi thu/chi và báo cáo; thanh toán bán/nhập gắn chứng từ gốc. Phân phối không được tạo chi lương, vẫn ghi chi phí hoạt động.

PUT /api/v1/finance/transactions/{id} sửa phiếu chi tự lập đã xác nhận của sổ hiện tại, gồm Tiền công thợ và Thưởng lễ ghi thủ công của Xưởng. Công thợ tổng tháng từ sổ giấy và giao dịch liên kết vẫn xử lý ở luồng gốc. Kiểm tra ngày cũ và ngày mới, chỉ sửa khi tháng mở và chưa có bản chốt sổ. Giữ mã phiếu và ghi nhật ký thay đổi.

Sổ Thu chi lọc theo ngày thực thu/chi trong financial_transactions.transaction_date, kể cả thu/trả nợ của phiếu kỳ cũ. Tổng quan/Báo cáo theo phiếu có chỉ tiêu đã thu từ các hóa đơn lập trong kỳ, có thể gồm lần trả sau kỳ; không đồng nghĩa tiền nhận trong kỳ. Bản chụp công nợ khi chốt năm vẫn theo mốc chốt.

Phiếu khách trả trước bên Phân phối dùng số phiếu thu cùng dãy `PP-PT-YYYYMM-NNNN`. SQLite V68 cấp số phiếu cho các khoản cũ đang dùng khóa thu nội bộ ở cột số phiếu và giữ khóa gốc để đối chiếu lịch sử.

Khi giao diện chọn tháng, khoảng ngày lọc Thu chi/Báo cáo là phần giao của tháng và kỳ năm. Phiếu chi thủ công và việc hủy giao dịch kiểm tra ngày gốc không thuộc tháng đã chốt; thanh toán nợ cũ có thể ghi vào tháng mới đang mở.

Bảng báo cáo theo ngày xếp ngày mới nhất trước và đếm tất cả phiếu bán đã xác nhận, gồm phiếu chuyển nội bộ sang Xưởng. Cột doanh thu và đã thu chỉ tính phiếu bán cho khách bên ngoài; chuyển nội bộ không tạo doanh thu hay lãi.

Truy vấn đọc Thu chi và Báo cáo nhận cả khoảng của kỳ đang mở dù đã kéo dài quá 400 ngày. Ngày kết thúc phải bằng hoặc sau ngày bắt đầu.

Báo cáo lãi gộp hóa đơn chỉ dùng giá nhập tham khảo theo ngày bán. Giá tham khảo bằng 0 hoặc thiếu được coi là chưa đủ dữ liệu; lãi hóa đơn và tổng tháng tương ứng để trống, không coi giá vốn là 0. Lãi này không phải giá vốn thực tế hoặc lãi quyết toán cuối kỳ.

`AnnualBookService` đọc dữ liệu theo từng sổ/năm cho bản in A4: khách, phiếu bán/nhập và dòng hàng, thanh toán, thu chi, công thợ Xưởng, tồn kho. Endpoint chỉ đọc và chỉ cho role vận hành xem sổ của mình; Admin không được xem. Mỗi phiếu bán trả cả tiền đã thu tại mốc chốt và tiền đã thu đến hiện tại để bản in phân biệt nợ lịch sử với nợ hiện tại. Phiếu nhập nội bộ Xưởng được trả riêng và không tính vào nợ nhà cung cấp. Giá trị tồn và lãi chỉ có khi đã chốt năm; không cộng tiền thu/trả nợ cũ vào lãi lần hai.
Sổ Xưởng trả phiếu nhập nội bộ trước ngày đầu kỳ để đối chiếu, nhưng tổng chuyển trong kỳ chỉ cộng phiếu có ngày thuộc kỳ. Sổ Phân phối trả phiếu xuất nội bộ trong kỳ và dòng hàng qua `transfersOut`/`transferItems`; những phiếu này không đi vào khách, doanh thu hoặc công nợ.
Phiếu nhập trong Sổ Xưởng trả mã và tên hồ sơ nhà cung cấp để nhóm khi in. Phần đã thanh toán tại mốc kỳ gồm tiền trả, giảm nợ và bù trừ có hiệu lực đến mốc đó.

Khách có phiếu bán được nhập lùi ngày vẫn xuất hiện trong Sổ cuối năm dù hồ sơ khách được tạo sau ngày kết thúc kỳ; ngày phiếu bán quyết định kỳ của giao dịch, không dùng `customers.created_at` để loại khách đó.

Sổ cuối năm từ chối kỳ chưa lưu ngày bắt đầu. Báo cáo tiền công theo tên kỳ lọc tháng theo ngày cuối tháng nằm trong khoảng đầu/cuối của kỳ, kể cả khi kỳ kéo qua năm dương lịch sau.
Trang bìa Sổ cuối năm in tên kỳ tự đặt của từng cửa hàng.
Giao dịch trong Sổ cuối năm trả tên người thu từ trường `receipt_receiver` đã lưu trên phiếu.

Sổ lấy khoảng ngày từ bản chốt năm của từng cửa hàng. Sổ Xưởng chưa chốt dùng khoảng ngày kiểm kê nháp nếu có. Tiền công tháng được in theo kỳ chứa ngày cuối tháng.

API tạo giao dịch thủ công chỉ nhận phiếu chi. Báo cáo và lịch sử vẫn đọc các khoản thu đã ghi.

Phiếu chi thưởng lễ dùng nhóm chi lương và được cập nhật từ Lịch nghỉ lễ.

Giao dịch Thu chi Xưởng chỉ bị khóa khi ngày giao dịch thuộc khoảng ngày của kỳ xưởng đã chốt; thu nợ cũ sau ngày chốt vẫn ghi vào kỳ mới.

Báo cáo bán theo sản phẩm lấy loại từ dòng phiếu. Báo cáo tồn và biến động lấy loại từ cặp sản phẩm và loại trên số dư, đồng thời cộng biến động theo đúng cặp đó.

## Màn hình liên quan

[finance](../../../../../../../../frontend/src/features/finance/FEATURE.md)

## Cập nhật rà soát 19/11/2026

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.

Báo cáo ngày trả đủ cột missing_standard; giá tham khảo NULL hoặc 0 không tạo lãi tham khảo ở tổng kỳ/ngày/sản phẩm. Test bằng dữ liệu MySQL thử, không chỉ mock JDBC.


Khoản chi tổng hợp tháng dùng mốc phân kỳ nội bộ, hiển thị tháng thay vì ngày thực chi và không đưa vào bảng chi theo ngày. Báo cáo /reports/monthly-margins lấy doanh thu bán ngoài, giá vốn nhập tay hoặc tham chiếu, chi hoạt động và công thợ. Công thợ lấy công theo kỳ và thưởng lễ theo ngày, cộng phiếu chi lương thủ công. Ứng và trả lương qua kỳ công không được cộng lần nữa vào chi phí.

Báo cáo nhập – xuất – tồn Phân phối tính giá trị cuối khoảng xem từ lớp phiếu nhập mới nhất theo cặp sản phẩm–loại. Thiếu lớp giá thì trả null.

Profile `sqlite`: `FinanceService` và `AnnualBookService` hỗ trợ SQLite bằng các hàm thập phân `decimal_*`, tính giá trị tồn Phân phối LIFO chính xác bằng `BigDecimal`, chuẩn hóa ngày/giờ và biểu thức cuối tháng qua `SqlDialect`.

## Cập nhật audit SQLite 29/11/2026

- `FinanceService.salesByProduct`: bổ sung `ORDER BY revenue COLLATE decimal_text DESC` trên SQLite để sắp xếp doanh thu theo giá trị số học thay vì thứ tự chuỗi.
- `FinanceService.voidTransaction`: kiểm tra thêm `isDateInClosedMonthlyBook` tương đương `updateManualExpense` để không hủy phiếu chi thuộc tháng đã chốt sổ tháng, trong khi giữ nguyên khả năng lập phiếu mới ở tháng còn mở. Có ca kiểm thử `SqliteDecimalAccuracyTest` và `SqlitePeriodLocksMatrixTest`.

Thu chi lưu nguồn ghi từ sổ giấy độc lập với cờ tổng tháng. Nhập theo ngày từ sổ giấy giữ ngày chi đã chọn.

Báo cáo lãi gộp, lãi tháng và doanh thu tính giảm nợ theo ngày phiếu thu. Số thực thu lấy riêng trường amount.

Sổ in Xưởng dùng chung nghiệp vụ số dư sổ khách, gồm tiền thu chung, tiền thu gắn phiếu, giảm nợ, bù trừ, phí dịch vụ và sổ cũ. Dữ liệu giữ riêng ngày chốt và ngày in.
