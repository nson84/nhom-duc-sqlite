# Khung giao diện dùng chung

Hàng nút chung ở cuối popup không có đường kẻ phía trên.
Ô tìm kiếm dùng chung bo góc ngoài ở cả đầu nhập và đầu nút kính lúp. Viền focus chạy theo khung ngoài.
Dropdown chọn giá trị đóng khi vùng chứa ô chọn cuộn. Cuộn danh sách lựa chọn được giữ trong dropdown.
Nền nổi bật của dropdown theo mục đang trỏ hoặc đang điều hướng bằng bàn phím. Mục đã chọn được nhận biết bằng chữ đậm.

AppShell cung cấp menu đúng role, đổi giao diện, chuông nhắc giá, avatar và điều hướng. Admin có Sao lưu/Cài đặt và tài khoản QR trong menu avatar; Xưởng có nhân sự; Phân phối không có nhân sự. Dưới1200px dùng Drawer; nội dung hỗ trợ cuộn bảng/modal theo từng màn.

Trên màn hình có thanh menu bên trái, khối tên cửa hàng giữ chiều cao 64 px bằng thanh đầu trang. Danh sách menu cuộn riêng khi thiếu chỗ.

Menu tài khoản hiển thị bản frontend VITE_BUILD_REVISION, backend version/revision và schemaVersion từ ReadyGate. Thiếu SHA thì development/unversioned, không tự nhận bản mới nhất. Metadata không chứa mật khẩu, JWT hoặc R2 credentials.


Menu in sổ hiển thị tên Sổ cuối kỳ.

Menu vận hành của Xưởng và Phân phối có mục Nhà cung cấp.

Phân phối mở danh mục Sản phẩm từ Nhập kho. Xưởng vào Sản phẩm từ sidebar.

Bảng danh sách chính của Phân phối đặt bộ phân trang cuối cùng ở đáy thẻ, cách mép dưới 12 px. Khi bảng dài, phân trang đi sau nội dung. Các báo cáo có nhiều bảng giữ bộ phân trang của từng bảng.

Mục Công nợ trên sidebar chỉ hiển thị bên Xưởng.

Thanh đầu trang có hai nút Quay lại và Tiến tới dùng lịch sử điều hướng giữa các trang. Nút bị vô hiệu hóa khi hết lịch sử tương ứng.

Menu Xưởng gom Nhân viên, Chấm công và Tiền công vào nhóm Nhân sự. Nhóm mặc định thu gọn khi mở trang ngoài Nhân sự.

Sidebar Xưởng có mục Quyết toán Xưởng. Phân phối mở Chốt tháng và Chốt kỳ từ trang Tồn kho.
