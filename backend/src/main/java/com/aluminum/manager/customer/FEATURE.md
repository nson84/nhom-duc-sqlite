# Khách mua và công nợ

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

SQLite V49 dùng cùng quy tắc so sánh tên khi tra khách và kiểm tra duy nhất trong từng sổ. Khác hoa thường hoặc dấu thanh không tạo khách mới riêng. Nếu dữ liệu SQLite V48 đã có hai tên xung đột, Flyway dừng nâng cấp và giữ cả hai hồ sơ để đối chiếu công nợ trước khi xử lý.

Danh sách khách trả thêm tiền thực thu và kg đã giao theo khoảng ngày bán, dựa trên phiếu xác nhận chưa đảo và chưa vào thùng rác.

Chi tiết từng khách trả thêm cùng hai số này để hiện đủ khối lượng đã giao, tiền hàng phải thu, tiền đã thu thực tế và nợ. Bấm từng hóa đơn để xem dòng hàng và các lần thanh toán.

`CustomerController`/`CustomerService` quản lý khách theo shop, nhắc nợ, danh sách phiếu và gắn khách; báo cáo năm của xưởng nằm trong factory. Tương thích profile `sqlite` bằng các hàm tổng hợp thập phân chính xác (`decimal_sum`, `decimal_subtract`) và chuẩn hóa ngày/giờ qua `SqlDialect`.

## Màn hình liên quan

Luồng tải PDF công nợ theo sổ dùng `GET /api/v1/customers/debt-export-customers` để lấy thông tin khách của sổ hiện tại. Tuyến chỉ đọc này không giới hạn theo tìm kiếm hoặc giới hạn 500 của màn danh sách. Frontend dùng số dư cuối kỳ của API `debt-statement` từng khách để quyết định xuất PDF.

[customers](../../../../../../../../frontend/src/features/customers/FEATURE.md)

Sổ cũ của khách Xưởng lưu ngày chốt trước kỳ và số tiền nợ. Nhập, sửa, xóa và đánh dấu chờ đối chiếu được lưu theo lịch sử. Tổng sau đối chiếu bằng số dư sổ cũ cộng tiền hàng trừ tiền đã thu phát sinh sau ngày chốt đến ngày xem. Khi chờ đối chiếu, tổng hiện Chưa xác định. Không tạo giao dịch tài chính.

Đối chiếu nợ sổ cũ được ghi theo ngày thao tác trên máy chủ kể cả khi tháng làm việc đã khóa. Kỳ quyết toán đã chốt vẫn được bảo vệ.

Danh sách khách hiển thị nhãn Chờ đối chiếu cạnh tên theo trạng thái sổ cũ đến cuối khoảng đang xem.

Phiếu thu Xưởng có thể kèm giảm nợ. Thu và giảm cùng thuộc một phiếu, dùng chung trạng thái hủy và khóa chống ghi trùng. Khoản giảm bị giới hạn theo đợt giao và số dư khách.
Chi tiết khách trả thêm invoiceDiscount từ chênh lệch tiền hàng và tổng phải thu trên phiếu bán ngoài đã xác nhận còn hiệu lực trong khoảng chọn.
Tổng phải thu trong báo cáo cả kỳ của Xưởng cộng số dư dương của từng khách tại ngày kết thúc báo cáo theo sổ công nợ, bao gồm dư nợ sổ cũ nếu đã đối chiếu.
Khách Phân phối có số tiền trả trước trong lịch sử thu. Số dư âm của khách trước khoảng đang xem được chuyển sang và trừ vào tổng công nợ của khoảng đó.
Phí dịch vụ cộng vào nợ khách Xưởng theo ngày ghi phí. Khoản phí không tạo biến động kho hoặc khoản thực thu.

Bản in bảng kê Xưởng tải toàn bộ dữ liệu bằng một API đọc, gồm dòng sản phẩm của phiếu đã xác nhận, số dư và lịch sử khoản thu trong cùng giao dịch.
