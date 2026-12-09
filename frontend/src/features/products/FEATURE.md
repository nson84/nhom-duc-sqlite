# Chức năng products

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).

Bảng loại nhôm và lịch sử giá cuộn ngang bên trong modal khi cửa sổ hẹp; form và nút lưu vẫn nằm trong vùng modal có thể cuộn.

Hộp thoại lịch sử hiển thị tối đa 3 mốc gần nhất theo thứ tự ngày hiệu lực giảm dần, lần lưu mới hơn đứng trước nếu cùng ngày. Các mốc cũ vẫn được lưu để tra giá theo ngày phiếu. Mốc đang áp dụng hiển thị đủ giá, kể cả khi mốc được tạo trước khi hỗ trợ lưu giá bán. Mốc đã hết hiệu lực thiếu giá bán hiển thị dấu —.

### `/san-pham` — Sản phẩm

| | |
|--|--|
| File | `features/products/ProductsPage.tsx` |
| Ai dùng | Mọi role; Admin chỉ xem |
| API | catalog products/categories/purchase-prices |

**Chức năng**
- Danh sách SP theo shop: tìm mã/tên, lọc đang/ngừng KD
- Phân phối mở danh mục từ liên kết **Sản phẩm** trong Nhập kho. Khi xem danh mục, sidebar đánh dấu Nhập kho.
- Phân trang danh sách sản phẩm Phân phối nằm ở đáy thẻ với khoảng đệm 12 px. Khi bảng dài, phân trang nằm sau các dòng sản phẩm.
- Thêm/sửa SP (Admin không ghi): **mã, tên, ảnh, trạng thái** (không gắn giá / loại cố định)
- Danh sách sản phẩm ở cả hai sổ ẩn cột ảnh. Ảnh lưu khi bấm lưu sản phẩm trong form.
- Đơn vị quy đổi kg/tạ/tấn tự tạo nội bộ
- **Loại nhôm** có giá nhập theo tấn và các ô giá bán kg, tạ, tấn nhập riêng. Khi tạo loại hoặc đổi một trong bốn giá qua form sửa, hệ thống lưu cả bộ giá theo ngày hiệu lực. Lịch sử hiển thị bốn giá và cho áp dụng lại bộ cũ từ hôm nay. Dòng cũ thiếu giá bán chỉ xem được.
- Phiếu mới sử dụng Nhôm chung. Danh mục sản phẩm dùng để chọn thành phẩm Xưởng. Loại nhôm cũ vẫn tra cứu được để đối chiếu phiếu đã lưu.
- Tồn theo cặp **SP + loại nhôm** (kg) — **tồn riêng từng shop**, không chia sẻ
- Danh mục sản phẩm Phân phối hiển thị tồn theo kg với độ chính xác của dữ liệu kho.
- Trang Sản phẩm bên Phân phối đã bỏ nút **Đồng bộ sang Xưởng**.
- Ô giá loại: validate khi **blur** / **Lưu**; phải bội 500 đ (…,000 hoặc …,500)
- Khi chọn cập nhật giá nhập từ phiếu, hệ thống lưu mốc mới theo ngày phiếu và giữ mốc cũ, kể cả khi hai lần đổi giá cùng ngày. Bảng lịch sử hiện ngày bắt đầu và ngày kết thúc hoặc nhãn “Đã thay trong ngày”. Chuông trên header nhắc kiểm tra giá bán / kg, / tạ, / tấn. Thông báo chưa xem có chấm xanh ở mép phải; mở menu không tự đánh dấu đã xem, bấm vào thông báo mới đánh dấu đã xem và mở đúng loại để sửa. Có thể chọn “Đã cập nhật giá bán” để gỡ nhắc. Trạng thái xem và nhắc lưu trong trình duyệt theo từng shop; hiện chưa đồng bộ giữa các thiết bị.
- Khi đăng nhập, chuông đối chiếu nhắc giá trong trình duyệt với danh mục hiện tại của sổ đang xem và tự gỡ nhắc của loại nhôm đã bị xóa hoặc đổi tên; reset database không còn để lại nhắc giá của loại cũ.

## Bổ sung theo code hiện tại

Xưởng ẩn cột tồn vì không trừ tồn theo phiếu bán. Giá nhập theo loại là giá tham khảo, tách khỏi giá nhập thực tế trên phiếu.
Danh mục hiển thị cả Nhôm chung và các sản phẩm khác để chọn trên từng dòng phiếu nhập.

Mã sản phẩm mới được cấp khi lưu, dạng SP-0001 và tăng theo thứ tự trong danh mục.

Mã sản phẩm trong danh mục dùng dạng SP-0001. Khi nâng cấp hoặc dựng lại từ bản sao lưu cũ, hệ thống đổi mã cũ và mã tham chiếu trên dòng phiếu theo cùng bảng ánh xạ.

Form thêm sản phẩm có thể mở từ phiếu bán với tên đã nhập sẵn. Lưu xong quay về phiếu bán đang nhập.
