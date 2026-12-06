# Quyết toán xưởng và tổng hợp Admin

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

SQLite chia đơn giá phiếu nhập ở 8 chữ số lẻ như MySQL với cấu hình mặc định. Khi phân bổ giá trị kiểm kê theo lớp, nhân khối lượng trước khi làm tròn thành tiền ở 4 chữ số lẻ.

Mã kỳ dùng để tra cứu kiểm kê Xưởng, kể cả khi nhiều kỳ bắt đầu trong cùng một năm dương lịch.

Tồn đầu kỳ tổng và theo loại ưu tiên bản chốt chính thức kết thúc ngay trước ngày đầu kỳ, kể cả khi kỳ cũ chỉ có bản chốt số dư mà thiếu hồ sơ kiểm kê Xưởng. Số cân đã lưu vẫn là số người dùng kiểm kê.

`FactoryService` xử lý kiểm kê, phế liệu, báo cáo khách và công nợ. Bảng kiểm kê lọc nhập và giao theo đúng kỳ, và đọc tồn đầu kỳ theo loại từ số kiểm kê liền trước đã chốt. Giới hạn từng loại là `đầu kỳ + nhập − giao`, giới hạn tổng trừ thêm phế liệu đã bán. Khi nhập đơn giá tồn, hệ thống lấy số cân nhân đơn giá. Yêu cầu cũ thiếu đơn giá có thể dùng `FactoryLayerAllocator` để định giá theo các phiếu nhập gần nhất.

Phiếu bán phế liệu và lần thu phế liệu qua `ensureOpen` kiểm tra thêm tháng đã chốt. Quyết toán nhôm vẫn là phép tính của toàn kỳ năm; bảng phiếu bán thành phẩm, phiếu phế liệu và công nợ có thể xem theo tháng đang chọn.

Báo cáo năm lọc phiếu nhập và phiếu bán thành phẩm đúng ngày đầu và cuối kỳ, kể cả kỳ đầu tiên chưa có kiểm kê liền trước. Khi tồn kiểm kê vượt lượng có thể còn, báo cáo trả chênh lệch âm để đối chiếu và chưa tính chi phí nhôm hay lãi tạm tính. Nếu có bản chốt, `estimatedProfit` trả lãi đã lưu trong bản chốt.

Báo cáo `settlement` tổng hợp phải trả nhà cung cấp từ phiếu nhập ngoài đã xác nhận và các giao dịch trả tiền tương ứng, theo cùng khoảng ngày với phải thu khách.

Chốt năm ghi bản số dư `year_end_balances` trong cùng giao dịch với kiểm kê. Giá trị tồn cuối năm chuyển sang đầu năm sau; phải thu/phải trả tiếp tục theo phiếu gốc. Nợ bán phế liệu chưa gắn khách không nằm trong chỉ tiêu phải thu khách của bản chụp.

Kỳ quyết toán có `period_from` và `period_to` do xưởng chọn, không buộc 31/12. Báo cáo nhập, bán, phế liệu, chi phí và công nợ năm dùng khoảng ngày này. Kỳ tiếp theo bắt đầu ngay sau ngày chốt kỳ trước. Phiếu xưởng bị khóa theo ngày thuộc kỳ đã chốt, kể cả khi kỳ kéo qua hai năm dương lịch. Tiền công tháng được xếp vào kỳ chứa ngày cuối tháng; tiền công tháng giao giữa hai kỳ chưa được chia theo ngày.

Ngày bắt đầu và kết thúc dự kiến lưu riêng ở Tổng quan. Kiểm kê Xưởng chỉ lưu sau khi đã lưu ngày kết thúc; báo cáo quyết toán dùng đúng khoảng đã chọn. Ngày trong phần kiểm kê chỉ hiển thị, đổi tại Tổng quan.


## Màn hình liên quan

Chi phí nhân sự trong quyết toán năm tính thưởng lễ đã cấp một lần, gồm cả đã trả trực tiếp và chờ trả cuối tháng.

[factory](../../../../../../../../frontend/src/features/factory/FEATURE.md), [admin](../../../../../../../../frontend/src/features/admin/FEATURE.md)

## Tồn cuối chuyển sang đầu kỳ theo từng loại

GET /api/v1/dashboard/opening-inventory?year=...&month=... trả nguyên liệu đầu kỳ theo từng loại, ngày bắt đầu và ngày chốt nguồn. Bỏ month để xem đầu kỳ năm. Tồn đầu kỳ là bản đọc của lần chốt kết thúc ngay ngày trước đó; không tạo phiếu nhập, không ghi stock movement và không cộng kho lại khi reload. Nếu cùng ngày có bản chốt tháng và năm, lấy bản năm một lần. Bản tháng còn giữ vụn theo loại; vụn năm vẫn theo tổng kiểm kê hiện có, không tự chia vào loại.

V42 thêm year_end_inventory_categories, lưu kg và tên từng loại nguyên liệu trong cùng transaction chốt năm. Bản chốt cũ chỉ dùng chi tiết/historical movements khi tổng khớp; thiếu dữ liệu phải hiện thông báo cần đối chiếu, không tự chia tổng kg hoặc coi thiếu dữ liệu là 0. Không tự chạy migration vào database thật để test.

Audit b361221: closeYear và saveInventory khi kèm chốt lấy khóa ghi shop trước khi đọc/tính dữ liệu chốt, đồng bộ với guard ghi ngày nghiệp vụ. Không đổi phương pháp định giá, tiền công hoặc quy trình kiểm kê/chốt. Giới hạn nghiệm thu và kiểm thử đồng thời ghi tại docs/audit-next-main.md.

Kiểm tra ngày đầu kỳ xưởng dùng chung gợi ý ngày với Tổng quan: báo ngày chốt kỳ trước và ngày bắt đầu hợp lệ ngay sau đó.
Khi mở lại bản chốt năm Xưởng qua dashboard, kiểm kê trở về bản nháp, giữ các số lượng đã nhập để sửa và chốt lại.

Profile `sqlite`: `FactoryService` tương thích SQLite với `ON CONFLICT (year_number) DO UPDATE`, `GROUP_CONCAT` qua subquery `DISTINCT`, so sánh `DATE` và phép tính thập phân chính xác bằng `decimal_*` qua `SqlDialect`.

Kiểm kê cuối kỳ lưu đơn giá nhập tay trên dòng tồn và dùng số cân nhân đơn giá khi chốt. Bản cũ có thể dùng dữ liệu phân bổ theo phiếu nhập đã lưu.

Khi chuyển khỏi tháng đang mở, Tổng quan cho phép khóa rồi chuyển, chuyển và giữ tháng mở, hoặc ở lại. Chốt kỳ yêu cầu khóa các tháng đã mở hoặc có phát sinh trong khoảng kỳ. Tháng chưa mở và trống được bỏ qua.

Quyết toán xưởng trừ giảm giá chốt sổ khỏi doanh thu thành phẩm theo ngày ghi nhận, độc lập với giá bán gốc trên phiếu.
Quyết toán Xưởng hiển thị doanh thu dịch vụ riêng và tính khoản này vào lãi theo ngày ghi phí.

Chọn lại giá tham chiếu thông thường chỉ nhận phiếu nhập ngoài của nhà cung cấp. Dòng bán có sử dụng lô mua lại giữ giá tham chiếu phối trộn theo phân bổ vật tư.
