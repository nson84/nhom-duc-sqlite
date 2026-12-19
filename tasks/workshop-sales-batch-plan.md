# Kế hoạch nhập phiếu bán cho nhiều khách bên Xưởng

Đối chiếu SQLite desktop ở chế độ chỉ đọc cho thấy ngày 18/12/2026 có 6 khách và 10 phiếu bán, ngày 19/12/2026 có 5 khách và 9 phiếu bán. Cả 19 phiếu đều có một dòng sản phẩm.

## Luồng nhập đề xuất

1. Màn **Xưởng → Bán hàng** có hai nút **Phiếu bán** và **Nhập nhiều phiếu**. Nút **Phiếu bán** dùng cách ghi hiện có. Nút **Nhập nhiều phiếu** có một ô **Ngày giao chung** ở trên cùng, mặc định theo ngày làm việc trong tháng đang mở. Ngày này áp dụng cho cả đợt và chỉ sửa tại ô chung.
2. Mỗi khung là một phiếu riêng. Chọn khách, nhập đơn giá chung theo đ/kg rồi thêm một hoặc nhiều dòng sản phẩm và khối lượng. Thành tiền mỗi dòng, tổng khối lượng và tổng thanh toán cập nhật khi nhập.
3. Nút **+ Thêm phiếu khách khác** nằm dưới phiếu cuối. Có thể chọn lại cùng một khách nếu cần hai số phiếu riêng. Phiếu mới dùng ngày giao chung và có ô giá riêng. Khi có nhiều phiếu, có thể thu gọn từng khung và vẫn thấy tên khách, kg và tổng tiền.
4. Bấm **Tạo phiếu**. Hệ thống cấp mã và lưu từng phiếu bán như luồng hiện tại, rồi chuyển bộ lọc sang **Nháp** và chọn sẵn các phiếu vừa tạo. Bấm **Xác nhận phiếu đã chọn** để kiểm tra số phiếu và tổng thanh toán trước khi xác nhận. Khi xác nhận thành công, bộ lọc về **Tất cả** và danh sách tải lại. Nếu có lỗi, giữ bộ lọc **Nháp** để sửa.

## Cách triển khai

### 1. Tạo và xem trước nhiều phiếu

- [ ] Thêm điểm vào trên màn Bán hàng Xưởng và tái sử dụng danh mục khách, sản phẩm, giá chung đ/kg và quy tắc kiểm tra ngày từ form hiện có.
- [ ] Giữ riêng giá, dòng sản phẩm và tổng tiền của từng khung. Áp dụng quy tắc trừ đúng 500 đ nếu lẻ ở tổng thanh toán của từng phiếu, giống khi lập riêng từng phiếu. Thành tiền dòng giữ theo đơn giá và kg.
- [ ] Kiểm tra một đợt 8 phiếu, gồm nhiều dòng trong một phiếu và hai phiếu cùng khách.

### 2. Lưu nháp nhiều khách

- [ ] Bổ sung thao tác lưu nhiều nháp dành cho Xưởng, dùng cùng logic tạo phiếu chuẩn. Luồng nhập tháng hiện có chỉ nhận một khách nên tiếp tục dùng riêng cho mục đích đó.
- [ ] Kiểm tra toàn đợt trước khi hoàn tất và từ chối khi các phiếu gửi lên khác ngày giao chung. Một phiếu lỗi thì hoàn tác lưu cả đợt và giữ nội dung đã nhập để sửa. Dùng khóa gửi lại theo từng phiếu để lần thử lại khi mất kết nối không sinh mã trùng.
- [ ] Kiểm tra lưu đúng số phiếu, đúng khách và giá, đúng trạng thái Nháp. Luồng tạo một phiếu thông thường tiếp tục đi qua điểm vào hiện có.

### 3. Xác nhận và kiểm thử

- [ ] Tái sử dụng thao tác xác nhận nhiều phiếu bán với danh sách ID được chọn. Xác nhận thành công chuyển **Nháp → Tất cả**, giữ khoảng xem và tải lại danh sách.
- [ ] Kiểm tra trên SQLite thử riêng. Đối chiếu mã phiếu, tổng thanh toán, công nợ, bản in và báo cáo với kết quả khi tạo từng phiếu. Thử tháng khóa, dòng thiếu khối lượng, một phiếu lỗi giữa đợt và gửi lại sau lỗi kết nối.
- [ ] Chạy kiểm thử frontend và backend trước khi đồng bộ Git.
