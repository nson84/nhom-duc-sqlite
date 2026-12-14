# Chức năng customers

Trong chi tiết khách Xưởng, **Ghi nhận khách trả tiền** tạo phiếu thu chung theo ngày thực nhận, phương thức và số tiền. Sổ thu tiền tổng hợp toàn bộ lịch sử, kể cả tiền đã thu theo hóa đơn. Bảng bên dưới liệt kê riêng phiếu thu chung. Mỗi yêu cầu lưu có mã chống ghi lặp, cùng một giao dịch được hiển thị trong Thu chi.

Chi tiết khách cho lọc theo tháng lập phiếu, chọn từng phiếu nợ hoặc tất cả phiếu còn nợ trong bộ lọc và thu hết số còn nợ trong một đợt (tối đa 500 phiếu). Ngày thực nhận xác định tháng ghi Thu chi. Sau khi thu từng phiếu hoặc theo đợt, màn hình mở biên nhận để in/PDF. Biên nhận và lịch sử in có VietQR tài khoản nhận nếu đã cấu hình, với số tiền để trống. Danh sách nợ vẫn dùng QR điền số còn nợ.

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).

Bảng khách, hóa đơn và nhắc nợ cuộn ngang bên trong bảng khi cửa sổ hẹp; các modal chi tiết cuộn nội dung theo chiều cao viewport.
Các thẻ tổng hợp trên danh sách khách dùng nhãn ngắn để các số thẳng hàng. Thẻ Đã thu đến nay tính trên các hóa đơn đang lọc.
Khung thông tin khách đặt nhãn, tổng khối lượng và số kg theo loại cùng hàng khi đủ chỗ. Chi tiết theo loại tự xuống hàng khi khung hẹp.
Trong bản in lịch sử mua hàng, ngày trả, số tiền và nhãn thanh toán nằm ở các cột thẳng hàng. Nhãn tiền mặt màu xanh lá, chuyển khoản màu xanh dương.
Tại chi tiết khách, tài khoản vận hành của sổ có thể bấm Sửa thông tin để cập nhật tên, số điện thoại, ghi chú và trạng thái khách. Thông tin hiển thị cập nhật ngay sau khi lưu.

### `/khach-mua` — Khách mua (công nợ nhẹ)

Phiếu xuất nội bộ Phân phối → Xưởng vẫn cộng kg đã giao cho khách/nơi nhận nội bộ, nhưng không cộng giá chuyển vào tiền hàng phải thu, tiền đã thu hoặc nợ khách. Danh sách và chi tiết gắn nhãn Nội bộ; giá trị chuyển vẫn xem được trong chi tiết phiếu, tách khỏi công nợ khách.

| | |
|--|--|
| File | `features/customers/CustomersPage.tsx`, `CustomerDetailPage.tsx`, `debt-print.ts` |
| Ai dùng | PP + Xưởng ghi/xem shop mình; **Admin chỉ đọc, xem gộp** cả hai shop |
| API | `/customers`, reminders, `stock-documents/{id}/customer`, payments; settings (đọc TK ngân hàng khi in QR) |

**Chức năng**
- Bốn ô tổng kg đã giao, tiền hàng phải thu, tiền đã thu từ các hóa đơn đã lọc tính đến nay và nợ còn lại cộng theo danh sách khách và khoảng ngày bán đang lọc; bảng khách hiện tiền hàng, tiền thu, kg giao và nợ. Tiền thu tính từ các hóa đơn thuộc khoảng ngày bán đã lọc, kể cả lần thanh toán sau khoảng đó.
- Tổng kg đã giao ở danh sách khách và chi tiết từng khách hiển thị thêm số kg theo từng loại, cùng phạm vi khách/ngày đang xem.
- Danh sách Khách mua Phân phối mặc định xem cả kỳ ở Tổng quan. Có thể lọc theo khoảng ngày và xóa bộ lọc để trở về cả kỳ. Tổng tiền thu gắn với các phiếu đang lọc, kể cả lần thanh toán ghi sau ngày bán.
- Chi tiết khách dùng kỳ và tháng từ Tổng quan cho danh sách hóa đơn. Sản lượng khi xem cả kỳ dùng đúng ngày đầu và cuối kỳ, kể cả kỳ đi qua hai năm.
- **In hóa đơn đã lọc** dùng mẫu gọn như Sổ cuối năm: bảng hàng năm cột, từng lần trả có ngày và nhãn hình thức, dòng còn nợ. Tổng kết các phiếu đang lọc ghi tổng khối lượng và từng loại theo tấn, tổng tiền các phiếu, đã trả và còn nợ. Phiếu nội bộ chỉ cộng khối lượng.
- Danh sách khách theo shop (Admin: gộp + cột cửa hàng); badge còn nợ; banner nhắc đến hạn
- Chi tiết: kg đã giao / tiền hàng phải thu / đã thu từ các hóa đơn đã lọc theo ngày bán (tính đến nay) / còn nợ; bảng hóa đơn mặc định hiện tất cả, có thể lọc còn nợ hoặc trạng thái thanh toán. Bấm một dòng để xem chi tiết: sản phẩm, loại nhôm, số lượng, đơn giá, thành tiền, người xuất, người nhận, nhãn thanh toán. Thống kê sản lượng Xưởng lấy kỳ đang chọn ở Tổng quan. Lịch nhắc nợ
- **Trả nợ** từng phiếu: trả hết hoặc một phần, chọn **Hải**, **Thuấn** hoặc nhập tên người thu khác (không tự điền tên tài khoản) → **popup xác nhận** (số tiền, hình thức, người thu, còn phải thu sau lần này) rồi mới ghi `sales_payments`
- **In bảng đối chiếu nợ** (nút trên chi tiết khách Phân phối): in toàn bộ phiếu bán ngoài đã xác nhận trong kỳ, kể cả phiếu đã trả đủ. Mỗi tháng có số dư đầu tháng, tiền hàng, từng lần trả theo ngày thực nhận, giảm nợ nếu có và số dư chuyển tháng sau. Lần thu phân bổ nhiều phiếu giữ một dòng. Tháng chỉ có tiền trả vẫn được in. Thông tin chuyển khoản và VietQR nằm cuối bản in khi còn nợ và bật mã QR.
- Dòng giảm giá trên từng phiếu bán chỉ in từ 10.000 đ trở lên. Tổng tiền hàng và công nợ vẫn tính sau mọi khoản giảm giá.
- Nút mở thẳng bản xem trước cả kỳ. Phần tính cuối tháng căn số tiền theo cột, gồm tiền hàng, nợ hoặc tiền dư chuyển sang, tiền khách trả và giảm nợ nếu có, rồi đến tổng nợ hoặc tiền dư.
- Bản in công nợ Xưởng và Phân phối chỉ liệt kê từng khoản giảm nợ lớn hơn 50.000 đ. Số dư vẫn trừ mọi khoản giảm nợ và bù trừ vẫn hiển thị theo nghiệp vụ Xưởng.
- Bản in công nợ in đậm tên khách và khoảng ngày đối chiếu. Bảng dùng cỡ chữ 13 pt bên Xưởng và 16,25 px bên Phân phối.
- Bảng bán hàng trong bản in công nợ Phân phối dành 18% chiều rộng cho ngày bán để giữ ngày trên một dòng và 17% cho sản phẩm.
- Nút **Tải PDF khách còn nợ** nằm trong danh sách Khách mua của mỗi sổ. Nút tải một ZIP của đúng sổ đang mở, mỗi khách có số dư dương cuối kỳ một PDF riêng theo mẫu công nợ chia tháng. Tên tệp gồm tên khách và Xưởng hoặc Phân phối; trùng tên thì thêm mã khách. Phạm vi tải là cả kỳ ở Tổng quan và không phụ thuộc trang hoặc tìm kiếm hiện tại. Báo rõ khách không xuất được, kể cả khi vẫn tải được PDF của các khách khác. PDF được tạo từ hình ảnh các trang trên thiết bị.
  - Tùy chọn **Gắn mã QR VietQR** (số tiền = tổng còn nợ; nội dung dạng `TenKhach tra 7500000 18h05 05-11-2026`, không dấu, ≤50 ký tự)
  - Cần khai báo TK nhận ở `/cai-dat`; quét bằng app ngân hàng điền sẵn số tiền + nội dung
  - **In / Tải PDF** → chọn máy in “Lưu thành PDF” / “Microsoft Print to PDF”
- Sổ khách **theo shop** — cùng tên ở PP và Xưởng là hai bản ghi

### Luồng trả nợ / ghi thu

1. Mở khách mua → chi tiết → **Trả nợ** trên phiếu còn nợ **hoặc** chi tiết phiếu bán → nút thu.
2. Chọn trả hết / một phần + hình thức thanh toán.
3. Bấm **Ghi thu** / **Ghi nhận** → **popup xác nhận** (số phiếu, số tiền, hình thức, còn phải thu/chi sau lần này).
4. Xác nhận → ghi `sales_payments` (+ thu chi gắn phiếu). Hủy popup thì không ghi.

### Luồng in danh sách nợ + QR

1. Chi tiết khách Phân phối → **In bảng đối chiếu nợ**.
2. Hệ thống lấy giao dịch cả kỳ ở Tổng quan, sắp **ngày cũ → mới** và chuyển số dư qua từng tháng.
3. Nếu đã khai TK ở Cài đặt: mặc định gắn QR VietQR (có thể bỏ tích).
4. Xem trước trong modal → **In / Tải PDF**.

Bản xem trước Phân phối tải chi tiết sản phẩm và dữ liệu công nợ cùng một yêu cầu bảng kê. Ngày nhận tiền quyết định tháng ghi khoản trả, độc lập với ngày bán của phiếu được phân bổ.
Danh sách nợ Phân phối in đơn giá theo đ/kg. Giá trọn dòng được chia cho khối lượng kg và đánh dấu xấp xỉ nếu phần lẻ cần rút gọn. Cột thành tiền giữ số đã lưu.

File in: `features/customers/debt-print.ts`, QR: `utils/vietqr.ts`.

## Bổ sung theo code hiện tại

Chi tiết khách xưởng có thống kê năm và dòng phiếu theo kg; phiếu đã lập và xác nhận được xem là đã giao.

Chi tiết khách ẩn ghi chú hồ sơ. Nút Lịch nhắc nợ mở bảng lịch trong hộp thoại.

## Cập nhật rà soát 19/11/2026

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.


Trong chi tiết hóa đơn, app hiện nguồn phiếu, ngày và các lần đã trả. Nút Sửa cạnh ngày thanh toán có nền cam, dùng DD/MM/YYYY và không yêu cầu lý do. Bản in công nợ dùng ngày thanh toán đã lưu sau sửa.

Trong chi tiết khách Phân phối, nút **Thu nợ** mở các phiếu còn nợ của khách qua nhiều tháng. Có thể chọn phiếu, nhập ngày thực nhận và số tiền khách trả. Tiền phân bổ theo ngày phiếu cũ đến mới và có thể thu một phần phiếu cuối. Bảng xem trước hiển thị số thu và nợ còn lại. Sau khi ghi nhận, hệ thống mở biên nhận.

**Thêm lần thu** cho phép nhập tối đa 30 khoản trong một lượt, mỗi khoản có ngày thực nhận, số tiền, phương thức, giảm nợ và ghi chú riêng. Hệ thống phân bổ theo thứ tự ngày nhận tiền và chỉ phân bổ vào phiếu đã phát sinh tính đến ngày đó. Mỗi khoản hiển thị riêng trong lịch sử thu tiền.

Mục **Giảm nợ / Ghi chú** mặc định thu gọn ở từng lần thu. Thu gọn lại vẫn giữ các giá trị đã nhập.

Phần thực thu vượt số nợ có thể phân bổ được ghi thành **Khách trả trước** trên biên nhận và trừ vào số dư công nợ. Tiền trả trước chưa gắn với từng phiếu bán sau.
Form **Thu nợ** hiện tổng công nợ dự kiến sau lần thu, đã tính số dư trả trước, bên dưới số còn lại của các phiếu đang chọn.

Bảng **Thu nợ** giữ các phiếu còn nợ trong danh sách khi thay đổi ngày thực nhận. Các phiếu bán sau ngày nhận tiền vẫn hiện số nợ còn lại và chờ một lần thu có ngày phù hợp.

Ô **Giảm nợ** nằm cùng hàng với Ghi chú. Số giảm trừ vào nợ của các phiếu được phân bổ và hiển thị riêng trong lịch sử, biên nhận. Thu chi ghi số tiền thực nhận.

Lịch sử và chi tiết phiếu thu Phân phối hiển thị người trả đã lưu. Phiếu thu gắn hóa đơn cũ đọc lại tên người trả từ diễn giải giao dịch nếu có.

Lịch sử thu tiền Phân phối gom số thực thu và giảm nợ của các phiếu được phân bổ trong cùng một đợt. Hai đợt khác nhau trong cùng ngày giữ hai dòng riêng. Chi tiết mỗi phiếu bán vẫn ghi số tiền được phân bổ cho phiếu đó.

Biểu tượng ↻ cạnh ngày thực nhận cho sửa ngày của cả lần thu Phân phối. Các khoản phân bổ và dòng Thu chi liên quan dùng cùng ngày mới.

Trong chi tiết lần thu Phân phối, **Xóa lần thu** yêu cầu xác nhận rồi hủy toàn bộ tiền và giảm nợ đã phân bổ. Công nợ các phiếu được tính lại. Lịch sử giữ dòng **Đã hủy** để đối chiếu.

Lịch sử thanh toán trong chi tiết hóa đơn dùng biểu tượng ↻ màu vàng để mở sửa ngày thanh toán.

Bảng chi tiết phiếu bán của khách hàng ẩn cột Loại nhôm.

Số điện thoại hiển thị trong chi tiết khách hàng. Danh sách khách mua ẩn cột SĐT.

Chi tiết khách bên Phân phối mặc định xem tháng làm việc ở Tổng quan. Bộ lọc hóa đơn cho chọn **Cả kỳ** hoặc từng tháng thuộc kỳ đang xem, gồm tháng đã khóa. Khi thu nợ, khoản thu ghi theo ngày thực nhận và gắn với hóa đơn gốc.

Chi tiết khách Phân phối dùng bố cục của Xưởng gồm thông tin khách, tổng công nợ cả kỳ, lịch sử thu tiền và bảng phiếu bán. Bảng có tổng khối lượng và tiền hàng, năm cột dùng chung với Xưởng, bộ lọc tháng và nút in theo khoảng đang xem. Nút Thu nợ ở đầu trang mở form chọn các phiếu còn nợ.

Khi tải chi tiết phiếu để in bên Phân phối gặp lỗi xác thực, ứng dụng kiểm tra phiên hiện tại và thử tải lại một lần nếu phiên còn hợp lệ.

Chi tiết khách ẩn dòng khối lượng theo loại khi chỉ có Nhôm chung, vì số này đã hiện trong tổng đã giao.

Thẻ khối lượng đã giao trên danh sách khách mua chỉ hiển thị phần thập phân khi có phần lẻ, ví dụ 600 kg hoặc 600.5 kg. Thẻ ẩn dòng Nhôm chung khi đây là loại duy nhất.

Khối lượng đã giao trong chi tiết khách dùng dấu phẩy ngăn hàng nghìn và dấu chấm cho phần lẻ, ví dụ 11,277.5 kg.

Xưởng xem khối lượng, tiền hàng và trạng thái xác nhận theo phiếu. Sổ khách tổng hợp công nợ toàn thời gian và hiển thị cả lần thu theo hóa đơn trước đây. Nút ghi nhận tiền đặt trong sổ khách.

Sổ thu hiển thị tên khách, phương thức, người trả và người nhận riêng. Khi mở phiếu thu, người trả mặc định là khách đang xem và có thể sửa.

Chi tiết khách Xưởng gộp lịch sử giao hàng vào Phiếu bán, lọc theo tháng trong kỳ. Tổng và bản in tính các phiếu bán khách hàng đã xác nhận trong khoảng đang xem.

Khách mua của Xưởng hiển thị cả kỳ. Tiền thu tính theo ngày thực nhận, còn nợ gồm số dư đầu kỳ và phát sinh đến cuối khoảng. Bộ lọc tháng nằm trong bảng Phiếu bán.

Sổ cũ của khách Xưởng lưu ngày chốt trước kỳ và số tiền nợ. Nhập, sửa, xóa và đánh dấu chờ đối chiếu được lưu theo lịch sử. Tổng sau đối chiếu bằng số dư sổ cũ cộng tiền hàng trừ tiền đã thu phát sinh sau ngày chốt đến ngày xem. Khi chờ đối chiếu, tổng hiện Chưa xác định. Không tạo giao dịch tài chính.

Popup Lịch sử đối chiếu hiển thị tối đa 5 dòng mỗi trang, không cuộn bên trong bảng.

Danh sách khách hiển thị nhãn Chờ đối chiếu cỡ nhỏ ở góc trên bên phải tên theo trạng thái sổ cũ đến cuối khoảng đang xem.

Ở chi tiết khách Xưởng, form ghi nhận khách trả tiền mặc định người nhận là Hải và cho phép đổi trước khi lưu. Bật “Có giảm nợ khi chốt sổ”, chọn đợt giao và nhập tiền giảm để xem số nợ trước và sau lần thu trên hai dòng riêng. Lịch sử tách Thực thu và Giảm nợ.
Đợt đối chiếu dùng hai ô ngày riêng, nhập theo DD/MM/YYYY hoặc chọn trên lịch.
Tổng công nợ cả kỳ hiển thị tiền hàng và thực thu ở hàng trên, giảm nợ và số dư ở hàng dưới. Màn hình hẹp dùng một cột.
Khách Xưởng có mục Bù trừ công nợ. Chọn hồ sơ nhà cung cấp của khách, phiếu nhập mua lại và đợt bán, rồi ghi số tiền và ngày bù trừ.
Form bù trừ đặt ba ô ngày trên cùng một hàng ở màn hình đủ rộng.
Khi chọn phiếu nhập, form tự điền số còn phải trả vào ô Số tiền bù trừ. Có thể sửa số tiền nếu chỉ cấn một phần.
Trong Lịch sử thu tiền, cột Giảm nợ hiển thị 0 đ khi phiếu không có khoản giảm. Bảng lịch sử của khách Xưởng ẩn phiếu thu đã hủy, còn bản ghi hủy được lưu để đối chiếu.
Chi tiết hóa đơn trong hồ sơ khách hiển thị ghi chú ngay dưới sản phẩm và khoản giảm giá trong phần tổng thanh toán.
Khi ghi phiếu thu thiếu thông tin hoặc nhập sai, form hiện thông báo và cuộn tới trường lỗi đầu tiên.
Gợi ý khách và tìm phiếu theo tên đối tác hỗ trợ tìm tiếng Việt không dấu và không phân biệt hoa thường.
Tổng công nợ hiển thị tiền hàng trước giảm và cộng giảm giá trên phiếu bán với giảm nợ khi thu. Số dư dùng tiền hàng sau giảm trên phiếu.
Chi tiết khách Xưởng có Ghi phí dịch vụ. Khoản phí hiện riêng trong tổng công nợ và được thanh toán qua luồng Ghi nhận khách trả tiền.

Nút **In bảng kê nợ** của khách Xưởng mở thẳng bản xem trước cả kỳ đang xem ở Tổng quan, từ ngày bắt đầu kỳ đến hôm nay hoặc ngày chốt. Bản in giữ tiền gốc từng phiếu, liệt kê khoản thu, giảm nợ và bù trừ trong kỳ. Tiền trả trước được trừ trong tổng và ghi ngày nhận khi truy được khoản thu chung. Xem trước và in không ghi trạng thái tất toán.

Bản in bảng kê Xưởng Nhôm nhóm sản phẩm theo phiếu, liệt kê ngày giao, sản phẩm, khối lượng, đơn giá, thành tiền và tổng sau giảm nếu có. Các cột căn giữa.

Bảng kê nợ tách các đợt có khoảng đối chiếu đã ghi và số dư đúng 0 xuống Lịch sử đã tất toán trong bản xem trước. Các phiếu và khoản đã cấn đủ được bỏ khỏi bản in chính. Khi dữ liệu chưa đủ để xác định đợt, phiếu vẫn hiện trên bảng kê.

Bản xem trước bảng kê Xưởng mặc định hiện đầy đủ phiếu và giao dịch trong khoảng in, kể cả các đợt đã tất toán. Mỗi tháng có số dư đầu tháng, bảng phiếu bán và tổng tiền hàng, phí dịch vụ nếu có, từng lần trả theo ngày thực nhận (người trả, người nhận, phương thức và số tiền), giảm nợ và bù trừ nếu có. Số còn nợ hoặc tiền dư cuối tháng chuyển sang tháng sau. Tháng có giao dịch vẫn hiện dù không có phiếu bán. Dòng giảm giá từng phiếu dưới 10.000 đ được ẩn khi in, nhưng tiền hàng và công nợ vẫn tính sau giảm. Cuối bản in là tổng kết công nợ. **In phần còn nợ** dùng cùng bố cục trên các giao dịch còn lại sau khi bỏ những đợt đã tất toán được đối chiếu.

Bảng kê nợ Xưởng dùng chữ serif đen, đường kẻ mảnh và đầu bảng xám nhạt. Phần tính cuối mỗi tháng căn số tiền theo cột, ghi tổng tiền hàng, số dư chuyển sang nếu có và từng khoản cộng hoặc trừ phát sinh trước dòng tổng nợ hoặc tiền dư. Tháng bắt đầu giữa tháng ghi số dư đầu khoảng in. Khoản khách trả vẫn có bảng chi tiết theo từng lần nhận. Số còn phải trả cuối bản in dùng đỏ sẫm và có viền đậm để dễ đọc khi in đen trắng.

Trong chi tiết lần thu Phân phối đã phân bổ vào hóa đơn, **Sửa phiếu thu** cho sửa ngày, phương thức, người trả, người nhận và ghi chú. Chỉ lần thu gắn một hóa đơn và không có tiền trả trước mới sửa được số tiền.

Trong chi tiết khách Xưởng, **Phí dịch vụ** và **Bù trừ công nợ** mặc định thu gọn. Tiêu đề hiển thị số dòng trong từng bảng, kể cả 0. Nút ghi mới dùng được khi mục đang thu gọn.

In phiếu bán, lịch sử mua hàng và danh sách nợ tải chi tiết từng phiếu theo thứ tự để giảm tranh chấp SQLite. Khi gặp lỗi tạm thời, luồng in thử lại một lần và kiểm tra phiên nếu API trả 401.

Bản in phiếu bán theo tháng hoặc cả kỳ dùng một bảng cho mỗi ngày giao. Tiêu đề và dữ liệu trong bảng đều căn giữa. Mỗi dòng có số phiếu, sản phẩm, kg, đơn giá và thành tiền. Bảng ghi tổng kg và tiền hàng sau giảm trong ngày, sau đó cuối bản in ghi tổng của phạm vi đã chọn. Bảng kê công nợ Xưởng nhóm phiếu bán theo tháng, thêm cột ngày bán và cộng tổng của từng tháng sau giảm giá trên phiếu.
