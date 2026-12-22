# Chức năng stock

Lịch sử biến động tải theo giao của tháng và kỳ. Form thu hoặc trả nợ cũ kiểm tra trạng thái tháng theo ngày thanh toán thực tế.

VietQR trên hóa đơn bán ngoài chỉ điền số còn phải trả. Hóa đơn đã trả đủ hiện QR tài khoản nhận với số tiền trống và nhãn đã thanh toán.

Màn Công nợ đọc chi tiết phiếu kỳ trước qua `getCarryoverDocument`. Form cho chọn ngày thực thu hoặc thực trả độc lập với kỳ báo cáo; yêu cầu thanh toán gửi tháng tương ứng với ngày đó và cờ xác nhận nếu tháng đã khóa. Backend xác định kỳ theo ngày thanh toán. Tên người thu, trả hoặc nhận có thể bổ sung nếu cần in. Với phiếu bán, khi để trống người thu, backend dùng tên tài khoản theo quy tắc hiện có. Form từ màn phiếu vẫn theo tháng làm việc.

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).

Tồn kho Xưởng hiển thị sáu ô theo kỳ đã chọn ở Tổng quan. Tiền hàng nhập, kg nhập và giao Phân phối theo khoảng xem. Kỳ đã chốt hiển thị số dư đã chốt. Bảng tồn sổ hiện tại và thao tác kiểm kê Phân phối dùng cho kỳ đang làm việc. Danh sách phiếu nhập nội bộ và các biến động kho hiển thị trong khoảng ngày đã chọn.

Danh sách phiếu, tồn kho và bảng dòng hàng cuộn ngang riêng khi cần; modal nhập/bán ở cửa sổ thấp cuộn phần thân, giữ nút lưu/đóng ở footer trong màn hình.
Hàng đầu biểu mẫu phiếu giữ chiều cao nhãn nhất quán để các ô Nguồn phiếu, Ngày phiếu và Người nhập cùng mép trên.

Khi tạo phiếu nhập bên Xưởng hoặc Phân phối, ô **Người nhập** mặc định là Hải và có thể đổi trước khi lưu.
Trong chi tiết phiếu, nút Sửa cạnh ngày thanh toán có nền cam.
Ngày thu hoặc trả sớm nhất là ngày lập phiếu và phải thuộc kỳ đang mở khi ghi khoản mới. Chi tiết phiếu đánh dấu khoản cũ có ngày thanh toán trước ngày lập phiếu để đối chiếu và sửa bằng nút **Sửa**.
Form ghi thanh toán mặc định lấy ngày lập phiếu. Nếu phiếu thuộc kỳ trước, form gợi ý ngày đầu khoảng làm việc đang chọn. Người dùng có thể đổi sang ngày thực trả trước khi lưu.
Dòng bán dùng hai cột cùng độ rộng khi đủ chỗ. Nút xóa dòng nằm ở góc dưới trái, thành tiền ở góc dưới phải.
DeliveredByCategory hỗ trợ trình bày cùng hàng với tổng khối lượng trên chi tiết khách mua.
Các thẻ thống kê tồn kho có cùng kích cỡ. Phân phối hiển thị hai hàng, mỗi hàng ba thẻ trên màn hình rộng và giảm số cột khi màn hình hẹp.

### `/nhap-kho` — Nhập kho

Xưởng có mục **Chi tiết nhập lại từ khách** dưới tổng khối lượng. Mỗi khách có một dòng tổng số phiếu, kg và tiền hàng trong khoảng đang xem. Tìm theo tên và mở từng dòng để xem ngày, phiếu nhập, sản phẩm, đơn giá quy về đ/kg và thành tiền đã ghi của mỗi lô.

Trong chi tiết phiếu nhập Phân phối, dòng thanh toán được phân bổ từ lần trả chung hiện ngày thực trả và tổng tiền thực trả của lần đó dưới số tiền phân bổ.

| | |
|--|--|
| File | `features/stock/DocumentsPage.tsx` (`kind=PURCHASE`) |
| Ai dùng | Mọi role; Admin chỉ xem |
| API | stock documents purchase |

**Chức năng**
- Danh sách: nhãn **Nội bộ** / **Nhà cung cấp** trên số phiếu; lọc mặc định **Chưa thanh toán**; thêm Thanh toán một phần / Đã thanh toán / Nháp / Đảo·Hủy / Thùng rác
- Mỗi dòng phiếu nhập chọn nguyên liệu từ danh mục sản phẩm đang hoạt động, có NCC, ngày, người giao, người nhập, khối lượng và giá nhập tay. Khối lượng nhập theo kg, có dấu phẩy phân cách hàng nghìn. Đơn giá nhập theo đ/kg. Khi mở phiếu cũ để sửa, form quy đổi khối lượng và giá về kg. Nhãn cột căn theo mép trái của ô tương ứng, các ô cách đều nhau.
- Đã ngừng lập và xác nhận giao dịch nội bộ ở cả hai sổ. Phiếu nội bộ đã xác nhận vẫn hiển thị nhãn **Nội bộ** và có thể đối chiếu trong lịch sử.
- Ô **Người nhập** cho chọn Hải hoặc Thuấn. Khi trả tiền phiếu nhập, ô **Người trả tiền** gợi ý hai tên này và cho nhập tên khác, còn ô **Người nhận tiền** tự điền tên nhà cung cấp và cho sửa.
- Phiếu bán tự điền **Người nhận** theo tên khách mua khi ô này còn trống hoặc vẫn là giá trị tự điền; người dùng sửa Người nhận riêng thì thay tên khách không ghi đè phần đã sửa.
- Phiếu bán mới mặc định ngày hôm nay nếu nằm trong tháng đang mở. Khi nhập kỳ cũ, app ưu tiên ngày của phiếu bán vừa tạo trong cùng kỳ trên màn hình, rồi đến ngày bán gần nhất của phiếu đã xác nhận trong danh sách đang xem. Nếu chưa có ngày phù hợp, app dùng ngày đầu khoảng làm việc. Có thể sửa ngày trên phiếu trước khi lưu.
- Ngày phiếu có thể chọn lùi về năm 2025 để tự nhập dữ liệu lịch sử; kỳ Xưởng đã chốt sẽ khóa phiếu thuộc khoảng ngày đó.
- Phiếu mới lấy ngày hôm nay nếu nằm trong khoảng làm việc đang xem, kể cả ngày cuối khoảng. Khi xem tháng cũ, ngày mặc định là ngày đầu khoảng đang xem.
- Danh sách và chi tiết phiếu dùng kỳ đã chọn ở Tổng quan. Form không cho chọn ngày trước ngày bắt đầu hoặc sau ngày kết thúc đã lưu; năm đã chốt không nhận phiếu mới.
- Khi chọn tháng ở Tổng quan, danh sách và form phiếu chỉ dùng ngày trong phần giao của tháng và kỳ năm. Chỉ tháng đã bấm **Mở tháng** mới cho tạo, sửa, xác nhận, hủy hoặc đảo phiếu; lần thu/trả nợ mới được ghi ở tháng đang mở.
- Đơn giá thực tế nhập trên phiếu được lưu theo phiếu.
- Phiếu nhập ở cả Phân phối và Xưởng dùng **kg** và **đ/kg**.
- Xác nhận → cập nhật tồn/giá vốn theo `(product, category)`; không sửa dòng sau xác nhận
- Thanh toán (có **popup xác nhận** trước khi ghi) / đảo phiếu (reversal, mỗi phiếu đảo một lần)
- Trang Nhập kho hiển thị doanh nghiệp còn nợ nhà cung cấp từ phiếu nhập trong kỳ đang xem, không phụ thuộc ô tìm kiếm hoặc bộ lọc trạng thái; phiếu nội bộ không tạo nợ.
- Trang Nhập kho hiển thị **tồn đầu kỳ chuyển sang** theo từng loại, lấy từ bản chốt liền trước. Chọn tháng khác trong cùng kỳ không đổi số tồn đầu kỳ. Nếu chưa có nguồn chốt, màn hình báo chưa có dữ liệu chuyển sang.
- Ô tổng khối lượng đã giao trên Tồn kho hiện thêm kg theo từng loại: Phân phối tính tích lũy hiện tại, Xưởng theo kỳ kiểm kê đang chọn.
- Khi chọn tháng ở Tổng quan, Tồn kho hiện thêm số kg giao trong tháng (phần giao với kỳ năm) theo từng loại. Tồn sổ hiện tại và số lũy kế/kiểm kê năm vẫn giữ nhãn riêng, không được hiểu là tồn cuối tháng lịch sử.
- Xuất nội bộ Phân phối → Xưởng vẫn lưu phiếu bán và phiếu nhập cặp, trừ tồn Phân phối, cộng khối lượng đã giao; giá chuyển của phiếu mới nhập tay. Phiếu nội bộ không cộng doanh thu/lãi bán hàng ở Tổng quan và Báo cáo.
- Phiếu xuất nội bộ hiển thị Nội bộ ở ô khách hàng, không yêu cầu tạo hồ sơ khách. Phiếu nhập cặp dùng ngày phiếu xuất và chỉ hiện trong phạm vi đang lọc ở Xưởng.
- In phiếu PDF (xem trước + Lưu PDF); draft session. Bảng chi tiết và bản in không hiện cột mã nhôm.
- **Nháp / hủy / đảo / thùng rác** — xem mục [Luồng phiếu kho](#luồng-phiếu-kho-nháphủyđảo--thùng-rác) bên dưới

### `/ban-hang` — Bán hàng

| | |
|--|--|
| File | `features/stock/DocumentsPage.tsx` (`kind=SALE`) |
| Ai dùng | Mọi role; Admin chỉ xem |
| API | stock documents sale |

**Chức năng**
- Danh sách: nhãn **Nội bộ** / **Khách hàng** trên số phiếu; lọc mặc định **Chưa thanh toán**; Thùng rác cho phiếu **đã hủy / đã đảo**
- Khách hàng: **dropdown tìm kiếm** sổ khách; gõ tên mới được; sau lưu phiếu nếu chưa gắn khách → hỏi **Lưu khách hàng?**
- Ô **Người giao** trên phiếu bán mới của Phân phối và Xưởng mặc định là Hải. Có thể chọn Thuấn hoặc nhập tên khác. Form sửa lấy người giao đã lưu trên phiếu.
- Phân phối ghi khối lượng kg của từng cục và chọn đơn giá chung đ/kg, đ/tạ hoặc đ/tấn. Xưởng chọn từng thành phẩm, ghi khối lượng và chọn Tính theo từng sản phẩm (giá trọn dòng) hoặc Tính tổng khối lượng (đơn giá chung). Phiếu bán lưu ngày, người giao và người nhận. Người nhận mặc định theo tên khách và sửa được.
- Bán hàng Xưởng có hai nút **Phiếu bán** và **Nhập nhiều phiếu**. Cách nhập nhiều dùng một ngày giao và người xuất chung. Ô khối lượng khi rời ô, tổng từng phiếu và tổng cả đợt đều dùng dấu chấm thập phân và dấu phẩy hàng nghìn, ví dụ 4.5 kg và 1,234.5 kg. Mỗi khung có khách, đơn giá đ/kg, nhiều dòng sản phẩm tùy nhu cầu và tổng kg/tiền riêng. Đơn giá dòng và thành tiền là ô chỉ đọc, tính theo giá chung và khối lượng. Quy tắc trừ 500 đ áp dụng ở tổng thanh toán của từng phiếu trong cách nhập này.
- Trong **Nhập nhiều phiếu**, tên sản phẩm gõ tay được giữ khi chuyển ô và trong bản nháp. Nút **Sao chép dòng** nằm dưới ô **Sản phẩm**, tách khỏi nút xóa ở mép phải. Nút này chèn một dòng độc lập ngay bên dưới trong cùng phiếu, giữ sản phẩm và khối lượng, tính tiền theo đơn giá chung. Khi bấm **Tạo phiếu**, các tên mới trùng nhau trong cả đợt chỉ cần thêm một lần. Lưu sản phẩm sẽ gắn vào các dòng cùng tên. Bấm **Tạo phiếu** lần nữa để lưu cả đợt.
- **Tạo phiếu** lưu cả đợt thành các phiếu bán nháp độc lập. Màn danh sách chuyển sang **Nháp** và chọn sẵn các phiếu vừa tạo. Sau khi xác nhận nhóm phiếu bên Xưởng, danh sách chuyển về **Tất cả**. Nội dung đang nhập được giữ trong tab để sửa hoặc gửi lại khi có lỗi.
- Xưởng ghi khối lượng nhôm trong thành phẩm để quyết toán và Phân phối trừ tồn khi xác nhận bán. Chi tiết phiếu cũ giữ loại đã ghi, kể cả khi mở lại để xem hoặc in.
- Xưởng phải gắn khách mua trước khi xác nhận để cộng sản lượng và công nợ theo người. Phiếu xác nhận là hàng đã giao, không tạo đơn đặt hàng hoặc số còn phải giao
- Khi tạo hoặc sửa phiếu bán Xưởng, ô chọn đơn vị nằm ngang hàng với ô khối lượng trên màn hình rộng. Giá nhập tham chiếu được lưu nội bộ và ẩn trên biểu mẫu lẫn chi tiết phiếu bán.
- Phiếu m² đã xác nhận vẫn xem/in/đảo theo dữ liệu cũ. Phiếu nháp m² phải chuyển sang cân và nhập lại đơn giá trước khi xác nhận
- Phân phối **Nội bộ**: khớp SP theo mã **và** loại theo **tên** ở xưởng
- Snapshot: categoryId/tên loại, billingUnit, dài/rộng, quantityBase
- Chi tiết phiếu bán ẩn cột Loại nhôm, mã nhôm, giá vốn thực tế, giá vốn chuẩn và chênh lệch giá nhập.
- Ghi thu (có **popup xác nhận**), đảo
- Người thu tiền khi ghi thu gợi ý **Hải** hoặc **Thuấn**, vẫn cho nhập tên khác và in đúng tên đã chọn.
- **In PDF** trên bán hàng của cả Phân phối và Xưởng là một nút: xem trước hóa đơn rồi in / tải PDF (cùng cách với danh sách nợ). Hóa đơn có người bán, tên khách hàng, sản phẩm, loại nhôm, số lượng, đơn vị, đơn giá, thành tiền, và một VietQR
- Hóa đơn bán hàng in riêng dùng chữ nội dung 16,25 px, in đậm tên khách và ngày trên hóa đơn.
- **Nháp / hủy / đảo / thùng rác** — cùng quy tắc với nhập kho (mục luồng bên dưới)

### `/ton-kho` — Tồn kho

Xưởng hiển thị tổng tiền hàng đã nhập tích lũy, gồm giá trị chuyển nội bộ theo phiếu nhập và giá trị nhập ngoài. Thẻ tiền nhập trong kỳ dùng khoảng ngày kỳ kiểm kê và hiện dấu gạch nếu báo cáo chưa có dữ liệu.

| | |
|--|--|
| File | `features/stock/StockPage.tsx` |
| Ai dùng | Mọi role (đọc) |
| API | stock balances / movements |

**Chức năng**
- Bảng tồn theo **SP + loại nhôm** + giá trị tồn
- Thẻ Phân phối hiện tổng tiền hàng đã nhập từ phiếu còn hiệu lực, kg nhập/giao, tồn sổ và kết quả vụn/hao hụt kiểm kê gần nhất. Thẻ Xưởng hiện tiền và kg nhập trong kỳ chọn, kg giao, tổng vụn đã bán cộng vụn còn theo kiểm kê, hao hụt và giá trị cuối kỳ. Tiền hàng đã nhập không được gọi là giá trị tồn.
- Xưởng hiện thêm tổng kg đã nhập kho tích lũy (gồm nội bộ và nhập ngoài) và tồn sổ hiện tại, độc lập với ngày đầu kỳ kiểm kê. Thẻ “nhập trong kỳ” chỉ cộng phiếu có ngày thuộc kỳ; phiếu nội bộ trước kỳ vẫn có trong tồn sổ hiện tại. Lịch sử biến động gắn nhãn **Nội bộ** trên phiếu chuyển.
- Tồn kho Phân phối hiển thị kg ở thẻ tổng, bảng tồn và lịch sử biến động, giữ tới 6 chữ số thập phân theo độ chính xác lưu kho. Giá vốn trên biến động hiển thị theo kg. Xưởng dùng trang Quyết toán xưởng và kiểm kê cuối năm.
- Phân phối kiểm kê trong **Chốt tháng** hoặc **Chốt kỳ**: nhập kg nguyên liệu còn trong kho và kg vụn theo từng sản phẩm và loại. Form chốt kỳ liệt kê cả cặp hiện tồn 0, hiển thị toàn bộ dòng trong cùng bảng và tính hao hụt thuần bằng phần thiếu trừ vụn.
- Click dòng → biến động tồn

### Luồng phiếu kho (nháp / hủy / đảo → thùng rác)

Khi đóng form phiếu nhập/bán đã thay đổi hoặc chuyển trang trong ứng dụng, chọn **Tiếp tục nhập** để giữ form mở hoặc **Lưu nháp và rời** để nhập tiếp sau. Phiếu đủ thông tin vào danh sách **Nháp** của sổ. Phiếu chưa đủ thông tin nằm trong mục **Phiếu nháp trên thiết bị này** và có thể mở lại để sửa rồi lưu.

Mục phiếu nháp trên thiết bị luôn hiện toàn bộ nháp của sổ/tài khoản, kể cả nháp ở kỳ khác. Nháp khác kỳ đang chọn không mở sửa được cho tới khi chọn đúng kỳ; có nút xóa từng bản và xóa tất cả với xác nhận. Nháp chỉ trên thiết bị không nằm trong sao lưu database/R2 và sẽ mất khi xóa dữ liệu ứng dụng hoặc mất máy. Hãy hoàn thành và lưu phiếu vào database trước khi chuyển máy; bản nháp đủ điều kiện lưu vào database vẫn có trong backup.

Lịch sử chi tiền trên phiếu nhập hiển thị hình thức thanh toán, người trả và người nhận ở các cột riêng.

Popup ghi chi và ghi thu bố trí hai ô mỗi hàng trên màn hình rộng và một ô mỗi hàng trên màn hình hẹp. Khi số tiền nhập lớn hơn 0 và nhỏ hơn số dư, dưới ô số tiền hiện “Thanh toán 1 phần”. Nút “Thanh toán hết số còn lại” điền số dư vào ô số tiền để người dùng kiểm tra trước khi ghi nhận.

Áp dụng `/nhap-kho` và `/ban-hang`. Backend: `StockDocumentService.moveToTrash` chỉ chấp nhận phiếu **CANCELLED** hoặc phiếu **CONFIRMED đã có phiếu đảo** (`reversedBy`).

Ô ngày phiếu nhập/bán xác nhận lựa chọn ngay khi bấm ngày trong lịch, không đòi bấm thêm OK trong popup giờ. Người dùng vẫn có thể chỉnh giờ riêng.

| Trạng thái khi mở chi tiết | Nút chính | Ghi chú |
|----------------------------|-----------|---------|
| **Nháp** (`DRAFT`) | In PDF, Sửa, **Hủy nháp**, Xác nhận | **Không** có “Chuyển thùng rác”. Muốn dọn → Hủy nháp trước |
| **Đã hủy** (`CANCELLED`) | In PDF, **Chuyển thùng rác** | Ẩn khỏi danh sách chính |
| **Đã xác nhận**, chưa đảo | In PDF, Sửa khi kỳ và tháng còn mở (trừ chuyển nội bộ), Thu/Chi (nếu còn nợ), Đảo phiếu… | Không vào thùng rác |
| **Đã xác nhận + đã đảo** | In PDF, **Chuyển thùng rác** | Chỉ ẩn danh sách; **không** xóa cứng (đã gắn kho / phiếu đảo) |
| **Trong thùng rác** | In PDF, **Khôi phục** | Lọc danh sách “Thùng rác” |

**Hủy nháp vs thùng rác**
- **Hủy nháp:** `DRAFT` → `CANCELLED`. Không đổi tồn/tiền. Phiếu còn trong lọc “Đảo·Hủy” để tra cứu, không sửa/xác nhận lại.
- **Chuyển thùng rác:** ẩn khỏi danh sách chính (`trashed_at`). Phiếu **đã hủy** giữ tối đa **90 ngày** rồi purge cứng nếu không còn ràng buộc kho/thu. Phiếu **đã đảo** chỉ ẩn, không đếm ngày xóa cứng.

```
Nháp ──Hủy nháp──► Đã hủy ──Chuyển thùng rác──► Thùng rác ──(90 ngày, chỉ CANCELLED)──► Xóa cứng
  │                     ▲
  └─Xác nhận──► Đã xác nhận ──Đảo phiếu──► (gốc đã đảo) ──Chuyển thùng rác──► Thùng rác (chỉ ẩn)
```

## Bổ sung theo code hiện tại

Phiếu bán xưởng tự lấy dòng nhập gần nhất làm giá nhôm tham chiếu; giá bán nhập riêng. Phiếu xưởng mới không trừ tồn và không tính giá vốn bán hằng ngày. Mục tồn kho ẩn ở xưởng.

Tồn Phân phối theo khối lượng. Phiếu bán mới nhập giá tay.

Tạo phiếu bán Phân phối xác nhận và trừ tồn trong một giao dịch. Thiếu tồn thì không tạo phiếu.

### Bổ sung giao diện Tổng tồn kho

Phân phối hiển thị tổng giá trị tồn sổ, số kg đã nhập, đã giao và tồn sổ, có thể kiểm kê thực tế từng cặp sản phẩm/loại; số tổng không bị thay đổi khi tìm kiếm trong bảng. Xưởng hiển thị tóm tắt nhập, giao, phế liệu đã bán và hao hụt ước tính theo báo cáo quyết toán của năm hiện tại (không trừ tồn từng lần giao); có liên kết sang Quyết toán Xưởng. Chỉ tiêu phế liệu hiện là **đã bán**, không đại diện cho toàn bộ phế liệu chưa bán.

Khi kiểm kê Phân phối, người vận hành có thể khai số kg vụn nằm trong phần thiếu so với tồn sổ. Hao hụt thuần bằng phần thiếu trừ vụn. Cả lần cân không lệch tồn cũng lưu dấu vết; các số vụn/hao hụt ở trang Tồn kho là **bản chụp lần kiểm kê gần nhất theo từng SP/loại**, không phải tổng phát sinh trong năm. Chốt kỳ từ chối nếu còn sản phẩm/loại chưa kiểm kê, tồn đã phát sinh giao dịch sau cân hoặc có biến động sau ngày kết thúc kỳ (không thể dùng số cân hiện tại làm tồn quá khứ).

Xưởng: trang Tồn kho mặc định dùng năm làm việc đang chọn, có thể đổi năm để xem báo cáo kiểm kê; đồng thời hiển thị bảng tồn sổ hiện tại theo từng sản phẩm/loại nhôm (bao gồm hàng nhập nội bộ). Bảng tồn sổ không lọc theo năm; hàng giao khách không tự trừ tồn. Vụn đã bán, vụn chưa bán, tồn cuối kỳ và hao hụt lấy từ báo cáo/kiểm kê Xưởng theo năm được chọn.

Kiểm kê chốt kỳ Phân phối dùng ngày kết thúc đã lưu ở Tổng quan. Ô **Còn trong kho (kg)** và **Vụn nhôm** dùng dấu phẩy hàng nghìn, với tổng hai ô tối đa bằng tồn sổ. Backend chặn kiểm kê khi tháng chưa mở, kỳ đã chốt hoặc kho có biến động sau ngày kiểm kê. Khi chốt kỳ, các tháng thuộc phạm vi cần khóa theo quy tắc hiện có.

## Tồn cuối chuyển sang đầu kỳ theo từng loại

GET /api/v1/dashboard/opening-inventory?year=...&month=... trả nguyên liệu đầu kỳ theo từng loại, ngày bắt đầu và ngày chốt nguồn. Bỏ month để xem đầu kỳ năm. Tồn đầu kỳ là bản đọc của lần chốt kết thúc ngay ngày trước đó; không tạo phiếu nhập, không ghi stock movement và không cộng kho lại khi reload. Nếu cùng ngày có bản chốt tháng và năm, lấy bản năm một lần. Bản tháng còn giữ vụn theo loại; vụn năm vẫn theo tổng kiểm kê hiện có, không tự chia vào loại.

Tồn kho Phân phối mở hai form **Chốt tháng** và **Chốt kỳ**. Form hiển thị số dư đầu kỳ chuyển tiếp, nhận số cân thực tế và vụn, rồi tính hao hụt thuần theo tồn sổ. Chốt kỳ dùng ngày kết thúc đã lưu ở Tổng quan. Lưu số cân và chốt chạy cùng giao dịch; nếu một bước lỗi, cả hai được hoàn tác.

V42 thêm year_end_inventory_categories, lưu kg và tên từng loại nguyên liệu trong cùng transaction chốt năm. Bản chốt cũ chỉ dùng chi tiết/historical movements khi tổng khớp; thiếu dữ liệu phải hiện thông báo cần đối chiếu, không tự chia tổng kg hoặc coi thiếu dữ liệu là 0. Không tự chạy migration vào database thật để test.


## Chép phiếu từ sổ giấy

Phiếu nhập ngoài và phiếu bán mặc định **Ghi từ sổ** ở Xưởng và Phân phối. Nguồn hiển thị trong chi tiết phiếu, còn form tạo và sửa tự điền nguồn. App vẫn tạo mã phiếu. Ngày phiếu và ngày thanh toán dùng DD/MM/YYYY. Form phiếu bán ẩn ô giá vốn và giữ giá vốn nhập tay đã lưu khi sửa. Trong chi tiết phiếu, Sửa ngày cập nhật cùng khoản thanh toán, không yêu cầu lý do.

Khi chốt sổ tháng Phân phối qua màn Chốt sổ tháng, cùng số cân cập nhật tồn dùng để bán và được gom theo loại trong bản chốt. Số tồn dùng để bán được chuyển tiếp theo biến động kho.


Nhập kho có bộ lọc theo tháng hoặc cả kỳ, mặc định theo tháng ở Tổng quan. Khoảng xem áp dụng cho danh sách phiếu, lịch sử nhập nội bộ và công nợ từ phiếu nhập. Xưởng hiển thị khối lượng đã nhập từ khách trong khoảng này, tính từ các lô đã xác nhận còn hiệu lực. Ngày lập phiếu vẫn theo tháng làm việc. Màn chi tiết mở từ lịch sử nội bộ chỉ xem.

Danh sách phiếu Bán hàng của Xưởng và Phân phối mặc định xem tháng làm việc ở Tổng quan. Có thể chọn **Cả kỳ** hoặc tháng khác trong kỳ và tìm kiếm trong khoảng đang xem. Bảng phân trang toàn bộ kết quả trong khoảng này, với phiếu đã chuyển vào thùng rác xem ở bộ lọc riêng. Chọn tháng xem không đổi tháng làm việc. Khi xác nhận hàng loạt, chỉ chọn được phiếu nháp của tháng làm việc đang mở.

Trong **Nhập kho** bên Xưởng, có thể tích từng phiếu nhập nháp hoặc chọn tất cả phiếu nháp hợp lệ trong kết quả đang lọc. Nút **Xác nhận phiếu đã chọn** mở hộp thoại kiểm tra số phiếu và tổng tiền trước khi xác nhận. Mỗi lần xác nhận tối đa 500 phiếu của tháng làm việc đang mở.

Phiếu nhập nhà cung cấp có ô cước vận chuyển. Khi xác nhận, hệ thống tự lập khoản chi cùng ngày, liên kết phiếu nhập. Tổng tiền hàng, công nợ và thanh toán nhà cung cấp tính riêng.

Ở cả Xưởng và Phân phối, nếu tổng tiền hàng trên form phiếu nhập còn lẻ đúng 500 đ thì trừ 500 đ vào tổng. Form nhiều ngày chỉ trừ một lần, ưu tiên phân bổ vào phiếu cuối form. Khoản làm tròn được lưu vào giảm giá cấp phiếu và hiện trong chi tiết. Đơn giá, thành tiền từng dòng và cước vận chuyển giữ theo số đã nhập. Form phiếu nhập chưa có ô giảm giá thủ công. Khoản nhà cung cấp giảm khi trả nợ được ghi riêng trong luồng thanh toán.

Ô Nhà cung cấp gợi ý tên trong danh mục. Khi lưu phiếu có tên mới, app mời lưu hồ sơ cùng số điện thoại và ghi chú rồi gắn hồ sơ với phiếu.

Trang Nhà cung cấp dùng cửa sổ xem phiếu nhập và lịch sử thanh toán ngay tại trang, kèm thao tác Trả nợ khi còn dư nợ.

Dòng phiếu nhập cho nhập đơn giá hoặc thành tiền. Giá trị vừa nhập làm căn cứ tính ô còn lại. Khi nhập thành tiền, phiếu lưu đúng số tiền đã nhập và đơn giá đ/kg suy ra từ khối lượng hàng. Đơn giá tự tính hiển thị dấu ≈ và làm tròn đến đồng/kg trong form, chi tiết và bản in. Cước vận chuyển được ghi riêng.

Phiếu nhập ngoài đã xác nhận còn dư nợ có nút Trả nợ trong popup nhà cung cấp. Ngày thực trả quyết định tháng ghi sổ. Số đã trả và còn phải trả được tải lại sau khi ghi thành công.

Phiếu nhập nhà cung cấp tự điền Người giao theo tên nhà cung cấp khi ô còn trống hoặc đang dùng tên tự điền. Có thể sửa tên người giao trực tiếp trên phiếu.
Ô Nhà cung cấp trong phiếu nhập hỗ trợ tìm theo tên có dấu hoặc không dấu. Ví dụ, gõ `nha` sẽ gợi ý **Nhôm Nhà**. Khi chọn, form dùng tên đã lưu trong danh mục.

Ô Khối lượng trên phiếu nhập nhận 4193,5 hoặc 4193.5 cho 4193 kg và 500 g. Khi rời ô, hiển thị 4,193.5 kg với dấu phẩy hàng nghìn và dấu chấm thập phân.

Ô **Tổng cân (kg)** khi lập phiếu nhập Phân phối giữ giá trị trống hoặc 0 khi chuyển sang ô khác. Khối lượng hợp lệ vẫn phải lớn hơn 0 để lưu phiếu.

Bảng dòng hàng trong chi tiết phiếu nhập hiển thị sản phẩm, đơn vị, số lượng, đơn giá và thành tiền.

Khi vào ô Khối lượng, app chọn sẵn giá trị để nhập đè. Sau khi rời ô, số nguyên như 12287 hiển thị thành 12,287 kg.

Phiếu bán Xưởng mới theo ngày nhập kg và giá bán đ/kg của từng sản phẩm. Thành tiền bằng số kg nhân đơn giá. Phiếu Xưởng cũ lưu giá trọn dòng vẫn dùng giá trọn dòng khi sửa. Form sửa phiếu bán nhôm chung bên Phân phối mở với khối lượng thực giao và tổng tiền đã lưu. Có thể nhập giá bán đ/kg để tính lại tổng tiền, hoặc nhập tổng tiền để xem giá bán quy đổi.

Chế độ giá mặc định của phiếu mới được hiển thị ngay khi mở. Phiếu nháp đã lưu khôi phục chế độ giá đã chọn.

Phân phối dùng một cách nhập cho phiếu bán và phiếu nhập mới. Chọn tháng rồi thêm một hoặc nhiều nhóm theo ngày thực giao hoặc ngày thực nhập. Phiếu bán mới của Xưởng cũng mở thẳng theo tháng, mỗi dòng có ngày giao riêng và lưu nháp để xác nhận sau. Phiếu xuất nội bộ và sửa phiếu đã có dùng ngày trên phiếu.

Hộp thoại khi rời phiếu đang nhập có nút **Thoát không lưu** để bỏ phần vừa nhập.

Phiếu bán Xưởng theo ngày hiển thị sản phẩm, khối lượng, đơn vị và ô Giá bán trên cùng hàng khi đủ chiều rộng.

Trên phiếu bán Xưởng theo ngày, khung sản phẩm có khoảng đệm gọn và thành tiền nằm sát hàng nhập liệu.

Phiếu bán Xưởng nhập cả tháng xếp ngày giao, sản phẩm, khối lượng, đơn vị và đơn giá trên một hàng ở màn hình rộng.

Phiếu bán có ô chọn hoặc nhập tên sản phẩm. Khi bấm tạo phiếu với tên mới, app hỏi có muốn thêm sản phẩm. Sau khi lưu sản phẩm, form phiếu mở lại, giữ các giá trị đang nhập và gắn sản phẩm mới vào các dòng cùng tên. Danh sách gợi ý sản phẩm mở lại khi người dùng thao tác trên ô. Bấm tạo phiếu lần nữa để lưu.

Sau khi lưu đợt nhập cả tháng, app quay về danh sách phiếu bán, xóa bộ lọc tìm kiếm và chọn danh sách Nháp nếu đợt vừa lưu là phiếu nháp. Các phiếu hiển thị ngày giao của từng dòng đã nhập.

Form bán hàng gửi mã sản phẩm đã chọn bằng trường ẩn và thông báo cụ thể nếu thiếu sản phẩm, loại nhôm hoặc đơn vị.

Chi tiết khách dùng thống kê theo loại với tùy chọn ẩn dòng Nhôm chung khi đây là loại duy nhất.

Ô khối lượng phiếu bán dùng dấu chấm thập phân và dấu phẩy phân cách hàng nghìn. Nhập 80,5 hoặc 80.5 cho 80 kg rưỡi, đều hiển thị 80.5. Nhập 1000 sẽ hiển thị 1,000.

Khi lưu phiếu thiếu thông tin, form báo lỗi kèm số dòng và cuộn tới ô cần kiểm tra. Phiếu nhôm chung lấy đơn vị từ danh mục sản phẩm khi lưu.

Khi bấm Tạo phiếu bán, app kiểm tra thông tin, báo số dòng và cuộn tới ô lỗi trước. Nếu thông tin đã đủ, app liệt kê các tên sản phẩm mới, gộp tên trùng và mở lần lượt form thêm sản phẩm. Sau khi thêm, quay lại phiếu để bấm tạo phiếu.

Danh sách Nháp của Bán hàng cho chọn từng phiếu hoặc chọn tất cả kết quả bộ lọc rồi xác nhận một lần, tối đa 500 phiếu. Hộp xác nhận hiện số phiếu và tổng tiền.

Danh sách Nháp ở Nhập kho Phân phối cho tích chọn từng phiếu hoặc chọn tất cả phiếu nháp trong tháng làm việc đang mở. Hộp xác nhận hiện số phiếu và tổng tiền hàng, tối đa 500 phiếu trong một lần.

Các nút xác nhận phiếu nháp và số phiếu đã chọn nằm trên một hàng riêng dưới bộ lọc.

Gợi ý sản phẩm trong phiếu bán hiển thị tối đa bốn dòng cùng lúc và cuộn để xem thêm. Tìm theo phần tên, bỏ qua hoa thường và dấu tiếng Việt.

Phiếu bán cho chọn giá từng dòng hoặc giá chung cả phiếu ở luồng đơn giá đ/kg. Giá chung tự áp dụng vào thành tiền của từng dòng và các phiếu được tách từ đợt nhập tháng.

Danh sách Bán hàng hiển thị cột Khối lượng (kg), cộng khối lượng thực của các dòng trong mỗi phiếu.

Phiếu bán mở form Thêm khách hàng khi bấm tạo với tên mới. Sau khi lưu khách, form giữ các dòng hàng và chờ người dùng bấm tạo phiếu.

Phiếu bán khách có ghi chú giao nhận trong từng dòng hàng và giảm giá trực tiếp. Các ô này thu gọn mặc định. Khi nhập cả tháng, mở mục tùy chọn trên từng dòng để nhập giảm giá cho phiếu tương ứng. Chi tiết và bản in hiển thị ghi chú, tiền hàng, giảm giá và tổng sau giảm.

Cả Xưởng và Phân phối chỉ làm tròn **Tổng thanh toán** phiếu bán. Nếu tổng sau giảm giá còn đúng 500 đ lẻ so với nghìn đồng, form trừ 500 đ một lần và lưu khoản chênh vào giảm giá của phiếu. Khi lập nhiều phiếu trong một form, mức trừ áp dụng một lần cho tổng cả đợt và ưu tiên phiếu ở cuối form. Thành tiền hiển thị từng dòng giữ theo giá và giảm giá của dòng.

Dòng sản phẩm bán mới để trống khối lượng cho đến khi người dùng nhập.

Khi tạo phiếu nhập ở Xưởng, tùy chọn mua lại từ khách đánh dấu tất cả các dòng trong đợt nhập. Có thể chỉnh nguồn từng dòng trên phiếu đã lập. Tồn kho hiển thị lô theo phiếu nhập và cho đối chiếu số kg thực còn của lô cũ. Phiếu bán chọn lô cho từng dòng, điền số kg lấy từ lô. Ô Nguồn thường tự tính khối lượng dòng bán trừ số kg lấy từ lô. Chi tiết phiếu bán và bản in hiển thị dòng hàng như phiếu thông thường.

Trang Nhập kho của xưởng có nút Nhập nhôm từ khách. Mọi dòng trên phiếu mở từ nút này được đánh dấu mua lại. Trang Tồn kho hiển thị tổng kg đã mua từ khách qua tất cả các kỳ, kể cả lô đang chờ đối chiếu số thực còn.

Chi tiết phiếu nhập hiển thị thực chi và số tiền đã bù trừ. Bộ lọc và trạng thái thanh toán của phiếu nhập ngoài tính theo tổng thực chi và khoản bù trừ còn hiệu lực.

Nhập kho Xưởng có mục Hàng nhập từ khách, dùng chung bộ lọc tháng và cả kỳ. Các phiếu có dòng mua lại hiện nhãn Mua lại từ khách.

Phiếu bán chỉ cho chọn lô mua lại có ngày nhập từ ngày giao trở về trước. Khi nhập cả tháng, áp dụng ngày giao riêng của từng dòng. Khi sửa ngày giao về trước ngày nhập lô đã chọn, form yêu cầu chọn lại lô trước khi lưu.

Dropdown trên phiếu bán hiện lô đúng loại và đã đến ngày nhập đang chờ đối chiếu với nhãn Chờ đối chiếu tồn kho. Cần ghi số kg thực còn ở Tồn kho để chọn lô.

Phiếu nhập mới ở Phân phối nhập một dòng cho mỗi phiếu theo ngày, mặc định nguyên liệu Nhôm chung. Các ô cùng hàng giữ thẳng hàng khi nhãn xuống dòng hoặc khi thêm ngày nhập. Tổng cân gồm nhôm và dây. Khối lượng thực nhận bằng tổng cân trừ tổng kg dây của dòng và phải lớn hơn 0. Nhập giá nhôm để tính tổng tiền hoặc nhập tổng tiền để tính ngược giá theo kg thực nhận. Phiếu lưu theo giá hoặc tổng tiền nhập sau cùng. Cước vận chuyển vẫn ghi riêng. Phiếu nhập lưu nháp để xác nhận sau. Khi mở bản nháp nhập theo từng cục, form cộng các khối lượng cũ vào tổng cân của dòng.

Phiếu bán mới bên Phân phối dùng một dòng mỗi ngày giao, gồm sản phẩm Nhôm, tổng cân, khối lượng dây, khối lượng thực giao, giá bán/kg và tổng tiền. Ô tổng cân giữ nguyên khi để trống hoặc nhập 0 rồi rời ô. Khi tạo phiếu, tổng cân phải lớn hơn 0. Tiền hàng tính theo kg thực giao hoặc giữ đúng tổng tiền nhập tay. Ghi chú giao nhận và giảm giá vẫn mở theo từng ngày. Bản nháp cũ theo từng cục được cộng dồn vào tổng cân.

Ô **Ngày giao** trên phiếu bán theo tháng bên Phân phối nhận số ngày. Khi rời ô, form ghép với tháng giao hàng để hiển thị đủ ngày, tháng, năm. Ngày phải có trong tháng đã chọn và thuộc kỳ đang mở.

Phiếu bán theo tháng của Phân phối giữ các ô kg theo từng cục và đơn giá chung theo nhóm ngày. Phiếu bán xác nhận khi lưu.

Form nhập Phân phối hiển thị khối lượng với dấu phẩy tách hàng nghìn. Đơn giá lẻ hiển thị xấp xỉ khi ô không được chọn, ví dụ **≈ 72,000**, và hiện đủ phần thập phân khi chọn ô. Giá hiển thị xấp xỉ chỉ dùng cho giao diện; phiếu dùng giá nhập với tối đa bốn chữ số thập phân hoặc tổng tiền nhập tay để tính và lưu.

Form phiếu nhập mới ở Xưởng hiển thị tháng làm việc đã chọn ở Tổng quan. Mỗi dòng nằm trong một khung riêng, có nút xóa ở góc trên bên phải khi có nhiều dòng. Nút dưới ngày nhập sao chép ngày, nguyên liệu và đơn giá. Khối lượng, thành tiền nhập tay và cước để trống trên dòng sao chép. Các dòng cùng ngày được lưu chung một phiếu và cước trên các dòng được cộng vào phiếu ngày đó. Phiếu nhập lưu nháp. Form sửa tiếp tục dùng ngày của phiếu đã lập.
Phân phối có nút **Sản phẩm** ở đầu trang Nhập kho để mở danh mục của sổ, với viền và khoảng cách 12 px tới nút lập phiếu.

Màn Chi tiết khách mua dùng API phiếu kho để cập nhật lần thu Phân phối đã phân bổ vào hóa đơn.
