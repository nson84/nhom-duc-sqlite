# Chức năng finance

Thu chi tải lại trạng thái tháng khi đổi kỳ trong cùng tháng.

Hai nhóm Công nợ hiển thị mỗi phiếu trong một thẻ tự xuống dòng theo chiều rộng khung. Lịch sử hiển thị một dòng tổng tiền cho mỗi ngày thu hoặc trả, bỏ phần giờ. Các giao dịch gốc vẫn được lưu riêng.

Mỗi nhóm có ba ô có viền riêng cho nợ đầu kỳ, số đã thu hoặc trả trong kỳ và nợ cũ cuối kỳ. Các ô xếp dọc trên màn hình hẹp.

Tab **Lãi gộp hóa đơn** ở cả hai sổ cho nhóm theo ngày lập phiếu hoặc theo tháng. Bảng nhóm cộng doanh thu và giá vật tư của hóa đơn bán ngoài, trước chi hoạt động và tiền công. Nhóm thiếu giá vốn hiện trạng thái thiếu dữ liệu.

Phân phối dùng đơn giá thực tế từ phiếu nhập đã xác nhận gần nhất, cùng sản phẩm và loại nhôm, tính đến hết ngày giao. Nếu có nhiều phiếu trong ngày, ưu tiên phiếu có ID mới nhất. Đơn giá được tính từ tiền hàng chia số kg thực nhận. Phiếu bán cũ cũng được tính lại khi mở báo cáo.

Nút **Thu nợ** và **Trả nhà cung cấp** mở phiếu gốc trực tiếp. Ngày thực thu hoặc thực trả quyết định tháng ghi sổ, độc lập với tháng đang xem ở Tổng quan. Form gợi ý hôm nay trong kỳ đang làm việc và số nợ còn lại. **Ghi nhận** lưu ngay nếu tháng đã mở. Tháng khóa cần xác nhận thêm; tháng chưa mở hoặc kỳ năm đã chốt từ chối ghi.

Tài liệu màn hình trong thư mục này; đọc trước khi sửa và cập nhật cùng thay đổi. Xem [mục lục](../../../../docs/feature.md) và [quy tắc chung](../../../../docs/requirements.md).

Kết quả quyết toán lợi nhuận cả kỳ của Phân phối nằm trong Báo cáo. Kiểm kê và chốt thực hiện tại Tồn kho.
Quyết toán cả kỳ của hai bên dùng cùng thứ tự và nhãn cho doanh thu, thực thu, phải thu, tiền nhập, tồn, hao hụt, chi phí và lãi. Thực thu lọc theo ngày nhận tiền. Phải thu Xưởng theo sổ khách, còn Phân phối theo phiếu bán của kỳ hoặc bản chốt. Khối lượng hao hụt và chi phí hao hụt hiện trên hai thẻ riêng. Xưởng ước tính tiền hao hụt theo giá bình quân nhôm có trong kỳ. Chi phí hao hụt đã nằm trong chi phí nhôm khi tính lãi.
Thẻ tổng kết cả kỳ của Xưởng và Phân phối hiển thị **Lãi kỳ (chưa chốt)** với giá trị **-** cho tới khi chốt. Khi kỳ đã chốt, thẻ hiển thị **Lãi kỳ** và số tiền đã quyết toán. Giá trị tồn Phân phối trong kỳ còn mở vẫn theo tồn sổ hoặc số đã kiểm kê.

Báo cáo, Thu chi và Công nợ dùng kỳ đang chọn ở Tổng quan. Bộ lọc tháng trong Báo cáo chỉ thu hẹp phạm vi trong kỳ. Công nợ chuyển kỳ dùng toàn kỳ.

Khung Báo cáo giãn theo nội dung; bảng nhiều cột, gồm bảng tiền công, cuộn ngang trong bảng ở cửa sổ hẹp. Modal Thu chi dài cuộn thân và giữ footer nhìn thấy.

Tab Tồn kho của Phân phối giữ tiêu đề cột trên một dòng và đặt phân trang ở đáy thẻ, cách mép dưới 12 px.

Quyết toán cả kỳ Phân phối hiển thị riêng doanh thu phế liệu của sổ nếu có chứng từ xác nhận ghi riêng. Chi phí hoạt động dùng để chốt kỳ không gồm tiền công.

Tab **Công nợ chuyển kỳ** ở Báo cáo hiển thị cả kỳ năm đã chọn của cửa hàng. Nợ khách và nợ nhà cung cấp ghi số phiếu, nợ đầu kỳ, số thu hoặc trả trong kỳ, nợ cũ cuối kỳ và tổng thanh toán theo ngày.

Phân phối ghi rõ hướng thu hoặc trả trên các thẻ nợ kỳ cũ của khách và nhà cung cấp. Danh sách khách nợ kỳ cũ theo phiếu mặc định lọc phiếu còn nợ hiện tại và có thể lọc phiếu đã thanh toán đủ. Mục **Xem lịch sử trả nợ** trên mỗi phiếu hiển thị ngày và số tiền từng lần, kể cả nhiều lần cùng ngày.

Menu **Công nợ** của Xưởng mở trang riêng `/cong-no`. Phân phối xem công nợ chuyển kỳ trong tab tương ứng ở Báo cáo hoặc mở trực tiếp `/cong-no`. Trang dùng kỳ năm đang chọn ở Tổng quan và hiển thị toàn bộ công nợ chuyển kỳ của cửa hàng.
Hai sổ dùng cùng nhãn thẻ tổng công nợ chuyển kỳ, ghi rõ nợ kỳ cũ của khách, khoản đã thu hoặc còn phải thu và nợ kỳ cũ phải trả nhà cung cấp, khoản đã trả hoặc còn phải trả.
Trang và tab dùng chung ô tìm tên khách hoặc nhà cung cấp và số phiếu, hỗ trợ gõ không dấu. Mỗi nhóm lọc riêng theo số còn nợ hiện tại và phân trang tối đa 30 phiếu. Các thẻ tổng phản ánh cả kỳ khi tìm hoặc lọc danh sách.
Form thanh toán công nợ cho chọn ngày thực tế từ ngày lập phiếu đến hôm nay, độc lập với kỳ đang xem. Chỉ lưu vào tháng đã mở thuộc kỳ chưa chốt, và hỏi xác nhận thêm nếu tháng đã khóa. Lịch sử hiển thị các khoản trước, trong và sau kỳ. Nút thanh toán chỉ hiện khi phiếu còn nợ hiện tại.

### `/thu-chi` — Sổ thu chi

Bấm một dòng trong bảng để mở chi tiết và xem **Số phiếu**. Ô tìm kiếm vẫn hỗ trợ tìm theo số phiếu hoặc ghi chú ở cả Xưởng và Phân phối.

Bộ lọc cho phép xem cả kỳ hoặc từng tháng trong kỳ, kể cả tháng thuộc năm dương lịch tiếp theo. Nhãn hiển thị ngày đầu và cuối đang lọc. Bộ lọc chỉ đổi phạm vi xem, còn việc lập phiếu dùng tháng làm việc ở Tổng quan.

| | |
|--|--|
| File | `features/finance/FinancePage.tsx` |
| Ai dùng | Mọi role; Admin chỉ xem + chọn scope |
| API | finance transactions / summary |

**Chức năng**
- Khoản thưởng lễ đã nhận hiện là **Chi thưởng lễ**. Sửa trạng thái nhận trong Lịch nghỉ lễ để cập nhật phiếu chi.
- KPI: thực thu, chi hoạt động và lương, chi nhập hàng, chênh lệch tiền thu và chi. Các thẻ trong cùng hàng có cùng chiều cao. Thẻ chênh lệch ghi rõ thu nhiều hơn chi, chi nhiều hơn thu hoặc hai khoản bằng nhau.
- Admin không truy cập Thu chi hoặc Báo cáo.
- Lập và hủy phiếu chi thủ công. Chi tiết phiếu chi tự lập còn hiệu lực có nút Sửa phiếu để đổi ngày, nhóm, số tiền, người chi và ghi chú. Tiền công thợ và Thưởng lễ ghi thủ công của Xưởng sửa được trong phiếu chi. Công thợ tổng tháng từ sổ giấy và giao dịch liên kết dùng luồng gốc. Phiếu thuộc kỳ đã khóa hoặc tháng đã chốt sổ không sửa được.
- Dropdown **Khoản chi** có các khoản dùng chung ở hai sổ: Tiền điện; Dịch vụ mạng; Tiền rác; Cước vận chuyển; Tiền ăn mỗi ngày; Tiền nước + bánh kẹo giữa giờ; Tiền vật tư máy móc; Tiền sửa chữa hoặc thay thế bảo dưỡng. Loại đã chọn hiện ở danh sách/chi tiết và trong sổ cuối năm. Tiền điện, dịch vụ mạng, tiền rác, cước vận chuyển, ăn, nước và bánh kẹo, vật tư máy móc ghi vào chi phí hoạt động, mục sửa chữa ghi vào bảo trì; ghi chú được nối sau tên khoản chi.
- Chọn năm theo kỳ bắt đầu/chốt đã lưu, hiện hai mốc ngày; lọc loại giao dịch; tách biệt doanh thu ≠ tiền thu ≠ chi phí; tiền nhập chưa bán ≠ chi phí kỳ
- Kỳ chưa lưu ngày bắt đầu không tải số Thu chi theo năm; kỳ đang làm việc lấy đến ngày hiện tại. Bảng Tiền công trong Báo cáo lấy các tháng có ngày cuối tháng thuộc khoảng kỳ đã chọn, kể cả khi qua năm dương lịch.
- Thu chi và Báo cáo hiển thị tên kỳ tùy ý đã lưu trên Tổng quan cạnh khoảng ngày.
- Khi Tổng quan chọn tháng, Thu chi và Báo cáo dùng phần giao của tháng với kỳ năm; chọn Cả kỳ để xem lại toàn kỳ. Phiếu chi thủ công thuộc tháng đã chốt bị backend từ chối sửa/hủy.

### `/bao-cao` — Báo cáo

Khi chuyển giữa Cả năm và Tháng, khoảng ngày được tính từ kỳ đã tải. Báo cáo giữ bố cục trong lúc tải số liệu và chỉ áp dụng phản hồi của lựa chọn mới nhất.

Tab **Doanh thu & Lợi nhuận** của Xưởng hiển thị số liệu phiếu bán trong tháng khi chọn Tháng. Quyết toán theo kiểm kê chỉ hiển thị ở chế độ Cả năm ở cả hai sổ. Tab **Công nợ chuyển kỳ** luôn theo cả kỳ năm và ẩn nút chọn phạm vi.

Có thể xem cả kỳ đang mở đã kéo dài quá 400 ngày.

Báo cáo quyết toán Xưởng hiển thị lãi từ bản chốt nếu có. Khi chưa chốt và tồn kiểm kê vượt lượng có thể còn, báo cáo nhắc đối chiếu tồn đầu kỳ với số cân cuối kỳ trước khi tính lợi nhuận.

Phân phối hiển thị năm thẻ tổng hợp doanh thu và công nợ theo bố cục ba thẻ trên, hai thẻ dưới trên màn hình đủ rộng. Hai hàng trải hết cùng chiều rộng.

| | |
|--|--|
| File | `features/finance/ReportsPage.tsx` |
| Ai dùng | Mọi role (tab lương ẩn Phân phối) |
| API | reports profit / sales-by-product / inventory / payroll |

**Tabs**
1. **Doanh thu & lợi nhuận** — doanh thu, COGS, lãi gộp, LN thuần dự kiến, đã thu từ các hóa đơn lập trong kỳ (cộng cả lần trả sau ngày lập phiếu), chưa thu, nhập kỳ, lãi theo giá chuẩn; bảng theo ngày lập phiếu xếp ngày mới nhất trước. Cột số phiếu bán đếm cả phiếu chuyển nội bộ; doanh thu và đã thu loại chuyển nội bộ. Chi tiết phiếu nội bộ vẫn có trong tab lãi gộp hóa đơn với lãi bằng 0.
3. **Bán theo sản phẩm** — mỗi cặp sản phẩm và loại nhôm trên phiếu là một dòng; bộ lọc sản phẩm chỉ hiển thị tên sản phẩm (không kèm mã sản phẩm).
4. **Tồn / biến động kho** — mỗi cặp sản phẩm và loại nhôm trong kho là một dòng.
5. **Hao hụt Phân phối** — tổng hao hụt và thừa kiểm kê hiển thị theo kg trong hai thẻ cùng kích thước, kèm phiếu điều chỉnh trong khoảng ngày và liên kết đến Tồn kho để nhập số cân thực tế.
6. **Tiền công** — Admin + Xưởng; theo năm

Tab doanh thu và lợi nhuận của Xưởng hiển thị số liệu quyết toán theo năm, gồm trạng thái kiểm kê, doanh thu, tiền thực thu, chi phí và lãi quản trị.

Ô **Năm xem báo cáo** lấy ngày đầu/cuối kỳ đã chốt hoặc kỳ dự kiến, đồng thời chọn cùng năm cho quyết toán Xưởng và tiền công.

## Bổ sung theo code hiện tại

Phân phối ghi nước, bánh cho đội giao nhôm, bảo trì trong chi phí hoạt động kèm ghi chú; không có lựa chọn chi lương.

Báo cáo Phân phối hiển thị doanh thu, thực thu và công nợ.
Tab **Doanh thu & Lợi nhuận** hiển thị tổng kết kỳ ở chế độ **Cả kỳ** và nhóm thẻ tổng hợp tháng ở chế độ **Theo tháng**. Bảng chi tiết theo ngày có ở cả hai chế độ.
Tổng kết kỳ Phân phối hiển thị **Hao hụt (giá trị)**. Hao hụt tính theo chênh lệch giá trị tồn trước và sau các điều chỉnh kiểm kê bằng cùng phương pháp định giá tồn cuối kỳ. Lãi kỳ tính cả giá vốn hàng bán và hao hụt.

Tab Doanh thu & Lợi nhuận ở cả Xưởng và Phân phối hiển thị quyết toán lợi nhuận cả năm (gồm trạng thái Đã chốt năm / Đã kiểm kê đủ / Tạm tính theo tồn sổ, doanh thu, đã thu, còn phải thu, tiền nhập, giá trị tồn cuối năm sau kiểm kê, giá vốn & hao hụt, chi phí hoạt động và lãi cả năm), mặc định xem phạm vi Cả năm (Từ đầu kỳ) và cho phép chuyển sang Theo tháng đang chọn. Sổ thu chi gom khoản thu bán hàng và chi trả hàng nhập theo **ngày phiếu kho gốc** trong kỳ (kể cả thanh toán được ghi sau kỳ), còn chi phí độc lập theo ngày chi. Cột ngày trên từng khoản giữ ngày thực thu/chi để đối chiếu; không thay đổi ngày giao dịch trong cơ sở dữ liệu.

Phiếu chi Phân phối có nhóm bảo trì và bắt buộc ghi người chi. Phiếu chi mới bên Xưởng tự điền Hải ở ô người chi, có thể sửa hoặc để trống. Ghi chú phiếu chi là tùy chọn ở cả hai bên. Phân phối ẩn tab bán theo sản phẩm.

### Lãi gộp vật tư tham khảo theo hóa đơn / tháng

Tab **Lãi gộp hóa đơn / tháng** có doanh thu, giá vật tư theo giá nhập chuẩn tại ngày giao và lãi vật tư ước tính cho từng hóa đơn. Giá này không phải giá vốn thực tế của lô hàng. Không trừ tiền công, phụ kiện, hao hụt và chi phí hoạt động; **không** dùng làm lãi đã quyết toán. Nếu thiếu giá nhập chuẩn ở phiếu khách ngoài, số lãi để trống thay vì giả định giá vốn bằng 0. Phiếu chuyển nội bộ vẫn hiện trong bảng chi tiết, đánh dấu Nội bộ và lãi 0; số phiếu tháng tính cả nội bộ nhưng doanh thu/giá vật tư/lãi tháng chỉ cộng phiếu khách ngoài. Dữ liệu lấy từ `GET /api/v1/reports/invoice-margins`, chỉ hiện một sổ (không gộp cả hai).

## Cập nhật rà soát 19/11/2026

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.


## Chi sổ giấy và lãi tháng

Thu chi có lựa chọn Theo ngày từ sổ giấy để lưu ngày thực chi theo dạng DD/MM/YYYY. Nếu sổ chỉ có số tổng, chọn Tổng tháng từ sổ giấy. Chọn tháng, nhóm chi, tiền và ghi chú. Dropdown Khoản chi của Xưởng có Tiền công thợ và Thưởng lễ để ghi thủ công các khoản thuộc nhóm chi lương. Khi nhập tổng tháng từ sổ giấy, Xưởng có thêm khoản Công thợ đã trả đủ từ sổ giấy: nhập tên, tổng công và tổng ứng để hiển thị phần trả cuối tháng. Dùng khi đã trả đủ và chưa tính trong kỳ công trên app. Đây là khoản chi tổng hợp, không thay bảng công hoặc theo dõi lương chưa trả.

Tab Lãi gộp hóa đơn / tháng có bảng Lãi tháng sau chi phí (tạm tính): lấy lãi hóa đơn theo ngày bán trừ chi hoạt động và công thợ. Ưu tiên giá vốn nhập tay, sau đó tra giá tham chiếu. Thiếu giá vốn thì để trống lãi, không giả định bằng 0.
Bên Xưởng ghi công thức và các nhóm khoản chi ngay trên bảng lãi tháng để đối chiếu với Thu chi và Nhân sự.
Dòng **Tổng** ở cả Xưởng và Phân phối cộng số tiền hiển thị của toàn bộ các tháng trong phạm vi đang xem. Cột chi phí vẫn có tổng khi thiếu giá vốn. Tổng lãi có tháng thiếu dữ liệu hiển thị **Chưa đủ dữ liệu**.
Bảng lãi tháng bên Phân phối ẩn cột **Chi phí công thợ**.
Cột Khách / nơi nhận chỉ hiện nhãn Nội bộ cho phiếu chuyển nội bộ.

Báo cáo theo tháng lấy phần tháng thuộc kỳ, kể cả danh sách hao hụt. Báo cáo cả kỳ đang mở đến hiện tại, còn thẻ quyết toán ghi rõ nếu dùng mốc kiểm kê khác. Giá trị nhập – xuất – tồn Phân phối định giá tồn cuối khoảng xem theo các lớp nhập mới nhất tính đến mốc đó; nếu thiếu lớp thì báo thiếu dữ liệu.

Cước vận chuyển từ phiếu nhập nằm trong chi phí hoạt động. Chi tiết ghi số phiếu, nhà cung cấp, ngày nhập, khối lượng, tổng tiền hàng và có liên kết mở phiếu gốc.

Ghi chú cước vận chuyển hiển thị dấu phẩy phân cách hàng nghìn cho khối lượng và tiền hàng, kể cả phiếu đã lưu.

Phiếu chi lưu Cách ghi. Sửa phiếu mở lại đúng Theo ngày thực chi, Theo ngày từ sổ giấy hoặc Tổng tháng từ sổ giấy. Chi tiết phiếu cũng hiển thị cách ghi.

Luồng in báo cáo tải chi tiết phiếu lần lượt để giảm tranh chấp SQLite.
