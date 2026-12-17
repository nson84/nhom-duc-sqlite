# Sổ cuối năm

Màn **Sổ cuối kỳ** in kỳ đang chọn ở Tổng quan. Đổi kỳ tại Tổng quan rồi tạo bản xem trước mới.
Sổ lấy đúng khoảng ngày của kỳ đã chốt hoặc kiểm kê nháp; kỳ tiếp theo bắt đầu sau ngày chốt kỳ trước ở cả hai cửa hàng.
Kỳ chưa lưu ngày bắt đầu chưa tạo được Sổ cuối năm; kỳ đang làm việc chưa lưu ngày kết thúc dùng ngày hiện tại cho bản xem trước.
Trang bìa mỗi sổ in tên kỳ tùy ý đã lưu, ví dụ “Kỳ 02/2026–02/2027”.

`/so-cuoi-nam` tạo bản xem trước khổ A4 và gọi lệnh in của trình duyệt. Người dùng chọn **Lưu thành PDF** để có một tệp đóng quyển. Xưởng và Phân phối chỉ xem sổ của mình; Admin không truy cập màn này.

Bản in lấy toàn bộ kỳ làm việc, kể cả khi Tổng quan đang chọn một tháng trong kỳ.

Mỗi sổ có trang bìa, bảng tổng hợp khách và một chương tổng kết từng khách. Sổ thu, sổ chi theo nhóm, phiếu nhập và nợ nhà cung cấp, công thợ Xưởng và tồn kho cuối năm in sau đó. Giao dịch thu/chi lấy theo ngày giao dịch trong kỳ. Nợ tại ngày chốt giữ nguyên mốc chốt, còn nợ hiện tại tính cả lần trả sau kỳ. Phiếu bán chưa gắn khách in chi tiết trong mục riêng.

Khách được tạo hồ sơ sau kỳ nhưng có phiếu bán được nhập lùi ngày vào kỳ vẫn hiện trong bảng khách của kỳ đó.
Hai sổ in tổng kết từng khách với khối lượng và tiền hàng trong kỳ, đã thu từ đầu kỳ đến lúc in, khoản trả theo ngày và còn nợ. Số dư tại ngày chốt nằm dưới bảng. Với Phân phối, khoản thu đã gắn phiếu trong sổ được cộng theo ngày thực nhận, kể cả khoản trả sau kỳ. Các lần thanh toán của phiếu bán Phân phối chưa gắn khách vẫn in với ngày thanh toán, số tiền và hình thức.
Các bảng của Sổ cuối kỳ Phân phối căn giữa tiêu đề và dữ liệu theo cả chiều ngang và chiều dọc.
Mục **Khách còn nợ đến lúc in** của Phân phối cộng các phiếu còn nợ thành một dòng mỗi khách. Tiền phiếu, tiền đã thu trên các phiếu đó và số còn nợ được cộng riêng.
Tổng kết từng khách in tổng khối lượng và khối lượng từng loại nhôm theo tấn, tổng tiền các phiếu, tổng đã trả và tổng còn nợ đến lúc in.
Nếu khách chỉ có Nhôm chung, ô tổng khối lượng chỉ hiển thị số tấn.

Sổ chi nhóm riêng năm lựa chọn khoản chi mới của phiếu thủ công theo tên lưu trong nội dung; phiếu cũ vẫn theo nhóm kế toán hiện có. Bảng thu/chi không in cột Đối tác và Chứng từ.
Sổ thu ưu tiên tên người thu lưu riêng trên phiếu. Với phiếu cũ, sổ lấy tên trong diễn giải hoặc trường người thực hiện khi có dữ liệu. Số tiền căn giữa trên một dòng.
Sổ chi hiển thị cột **Người trả** theo người chi trên phiếu hoặc người trả đã lưu của khoản thanh toán nhà cung cấp. Nếu chưa ghi tên, cột hiển thị **—**. Số tiền căn giữa trên một dòng.

Phân phối không in chương Công thợ. Xưởng in tiền công từng tháng, từng người với các khoản lương cơ bản, tăng ca, thưởng, phụ cấp, khấu trừ, ứng, thực lĩnh và chi tiết ngày thưởng công/lễ. Thưởng lễ đã nhận trực tiếp không cộng lại vào lương; thưởng lễ chưa nhận được cộng vào lương và ghi rõ trạng thái. Dữ liệu tiền ứng cũ chỉ lưu tổng tháng, chưa có ngày ứng nên bản in ghi rõ điều này, không tự tạo ngày giả.

Bản in Sổ Xưởng bỏ chương nhập nhôm nội bộ và chỉ liệt kê phiếu nhập ngoài trong mục nhà cung cấp. Phân phối in chương phiếu xuất nội bộ sang Xưởng, có nhãn **Nội bộ**; giá trị chuyển không cộng doanh thu, tiền thu hay công nợ khách.
Mục phiếu nhập của hai sổ in một bảng cho từng nhà cung cấp với số phiếu, ngày, sản phẩm, khối lượng kg, đơn giá theo kg và tiền từng dòng. Dòng tổng kết cộng riêng khối lượng và tiền hàng theo phiếu trong kỳ. Phiếu trước kỳ có liên quan nằm trong phần riêng của cùng bảng. Số còn nợ tại ngày kết thúc kỳ đã trừ tiền trả, giảm nợ và khoản bù trừ áp dụng ở Xưởng.

Giá trị tồn và lãi lấy từ bản chốt năm nếu có; báo cáo đánh dấu tạm tính khi chưa chốt. Sổ này là bản in quản trị, không thay thế chứng từ kế toán hoặc báo cáo tài chính theo quy định. Dữ liệu có thể thay đổi khi tạo lại bản in sau khi nhập lùi ngày hoặc sửa lịch sử trước khi chốt.

Ngày đầu/kết thúc sổ lấy từ bản chốt của từng cửa hàng, nên hai sổ cùng tên năm có thể có ngày chốt khác nhau. Các số nợ và thanh toán dùng mốc cuối ngày chốt, không mặc định 31/12. Tiền công tháng được ghi vào kỳ chứa ngày cuối tháng.

Code: `AnnualBookPage.tsx`, `annual-book-api.ts`, `annual-book-print.ts`; backend `finance/AnnualBookController.java`, `finance/AnnualBookService.java`.

Phiếu bán chưa gắn khách sắp ngày mới trước, cùng ngày theo ID giảm dần. Bản chi tiết có bảng hàng, số đã thu, số còn nợ và nhãn thanh toán. Hình thức CASH/TRANSFER/OTHER in bằng Tiền mặt/Chuyển khoản/Khác.


Bản in Thu chi trình bày khoản tổng hợp từ sổ giấy theo tháng/năm. Ngày giao dịch có ngày thực tế hiển thị ngày/tháng/năm.

Bản in Thu chi định dạng số khối lượng và tiền hàng trong ghi chú cước vận chuyển bằng dấu phẩy phân cách hàng nghìn.

Sổ Xưởng lấy tiền đã thu và số dư theo sổ từng khách ở trang tổng hợp, chi tiết khách và danh sách còn nợ. Tiền thu đến lúc in tính từ đầu kỳ. Số dư hiện tại tính cả phát sinh sau kỳ. Phiếu đã gắn khách không gắn nhãn thanh toán theo từng phiếu.

Bảng Tổng hợp khách mua trong sổ in ẩn cột Điện thoại.
