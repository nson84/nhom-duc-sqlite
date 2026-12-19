# Phiếu nhập, bán và kho

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

`POST /stock-documents/sales/workshop-draft-batch` tạo nhiều phiếu bán nháp trong một giao dịch của Xưởng. Các phiếu cùng ngày giao, có khách hàng riêng và cùng đơn giá đ/kg giữa các dòng của một phiếu. Tái sử dụng luồng tạo phiếu bình thường và mã chống ghi trùng. Khi gửi lại, nội dung phiếu phải còn khớp với lần đã lưu.

Danh sách lô nhôm mua lại trả mã định danh phiếu nhập, tên sản phẩm và thành tiền gốc từng dòng cùng đơn giá quy về kg. Màn Nhập kho Xưởng dùng các giá trị này để tổng hợp theo khách trong khoảng đang xem.

Lịch sử biến động lọc theo khoảng ngày được gửi từ màn Tồn kho. Yêu cầu không có khoảng ngày vẫn trả tối đa 500 dòng gần nhất.

Khi xác nhận thanh toán nợ cũ trong tháng đã khóa mà yêu cầu không gửi năm làm việc, xác định kỳ theo ngày thanh toán và kiểm tra phiếu gốc lập trước kỳ đó.

`POST /stock-documents/payments/batch` ghi thu các phiếu bán ngoài đã chọn của một khách trong shop đăng nhập. Dòng gửi `expectedDebt` có thể thu một phần nếu số nợ còn khớp. Dòng thiếu trường này tiếp tục thu hết khoản còn nợ. Cả đợt lưu trong một giao dịch và dùng khóa đợt trên từng phiếu để gửi lại an toàn. Ngày nhận tiền phải thuộc tháng mở của kỳ đang làm việc.

`POST /stock-documents/payments/multiple` lưu nhiều lần thu của cùng một khách Phân phối trong một giao dịch. Hệ thống xử lý theo ngày thực nhận, giữ thứ tự nhập đối với các khoản cùng ngày và giữ mã biên nhận riêng cho từng khoản.

`advanceAmount` ghi phần tiền trả trước cùng lần thu và ngày thực nhận. Có thể gửi lần thu chỉ gồm tiền trả trước. Tiền trả trước vào Thu chi và số dư công nợ của khách.

Phân phối có thể gửi khoản giảm nợ theo từng phiếu trong đợt thu có thực nhận. Sổ thu chi ghi số thực nhận, khoản giảm lưu riêng và trừ số nợ của phiếu. Khi gửi lại, số thực thu và số giảm phải khớp giao dịch đã ghi.

Sửa ngày từ lịch sử thu của khách Phân phối dùng mã một khoản phân bổ và ngày cũ để xác định đợt thu. Tất cả khoản phân bổ cùng đợt ở ngày cũ và các dòng Thu chi liên kết được đổi ngày trong cùng giao dịch.

Hủy lần thu Phân phối dùng cùng phạm vi đợt thu, gỡ phân bổ khỏi phiếu và lưu giao dịch thu chi đã hủy. Mã chống ghi trùng được giữ để yêu cầu gửi lại không khôi phục khoản đã hủy.

`StockDocumentService` quản lý nháp/xác nhận/đảo/thu chi, theo dõi tồn Phân phối theo số lượng và chuyển nội bộ. Phiếu bán xưởng không trừ tồn; có giá nhập tham chiếu riêng, không phải giá vốn hằng ngày.

`GET /stock-balances` cộng cả phiếu nhập Xưởng nội bộ và ngoài vào tồn sổ hiện tại; ngày đầu kỳ không lọc tồn hiện tại. `GET /stock-movements` trả `internal` từ phiếu gốc để màn Tồn kho gắn nhãn trên dòng biến động.

Phiếu nhập/bán đã xác nhận (không phải chuyển nội bộ) được sửa khi tháng và kỳ của phiếu còn mở. Dịch vụ hoàn tác biến động kho cũ, cập nhật dòng hàng rồi xác nhận lại trong một transaction, giữ nguyên mã phiếu, thời điểm xác nhận gốc và các khoản thanh toán. Tổng mới phải không nhỏ hơn tiền đã thanh toán; kỳ đã chốt bị khóa. Khi đảo phiếu nội bộ cũ, dịch vụ xử lý cả cặp.

Phiếu Xưởng bị khóa khi ngày phiếu thuộc khoảng ngày của kỳ kiểm kê đã chốt, kể cả khi kỳ chốt đi qua 31/12. Giao dịch sau ngày chốt vẫn ghi được trong cùng năm dương lịch.

Phiếu đã hủy hoặc đã đảo được chuyển vào thùng rác. Giá trị `trashed_at` trống trước lần chuyển đầu tiên là trạng thái hợp lệ; chuyển và khôi phục không lỗi khi đọc giá trị này.

Khi request mang tham số `workingYear`, API chỉ liệt kê/mở phiếu trong kỳ của cửa hàng đó. Tạo, sửa và xác nhận phiếu phải có ngày từ mốc đầu kỳ đến mốc cuối đã lưu; kỳ đã chốt không cho ghi thêm. Kiểm tra server áp dụng cả khi nhập ngày bằng tay.

Tham số `workingMonth` thu hẹp ngày tạo/sửa phiếu vào tháng đang chọn. `shop_month_periods` chỉ cho tạo, sửa, xác nhận, hủy, đảo phiếu thuộc tháng đã mở và chưa khóa; thanh toán nợ cũ vẫn được ghi ở ngày thuộc tháng đang mở.
Ghi thanh toán mới từ chối ngày trước ngày lập phiếu. Sửa phiếu đã xác nhận không cho dời ngày lập qua ngày của bất kỳ khoản thanh toán đã ghi nào.

## Màn hình liên quan

Khi tạo hoặc sửa phiếu bán Xưởng, backend tự ghi giá tham chiếu từ dòng nhập đã xác nhận, chưa đảo, gần nhất của cùng loại tính đến thời điểm phiếu bán.

API tồn kho trả thêm tổng kg nhập và giao từ phiếu đã xác nhận, chưa đảo, để popup kiểm kê tính hao hụt. Ghi điều chỉnh vẫn dùng chênh lệch giữa số cân và tồn sổ.

API tồn kho còn trả tổng tiền phiếu nhập đã xác nhận, chưa đảo phân bổ theo tỷ trọng dòng hàng sau giảm giá, để trang Phân phối hiện tổng tiền đã nhập. Số này là chi phí mua tích lũy, không phải giá trị tồn kho hiện tại hay giá vốn hàng đã bán.

`GET /stock-documents/delivered-by-category` cộng kg theo tên loại từ phiếu bán đã xác nhận, chưa đảo. Có thể lọc ngày phiếu, loại nhôm và danh sách khách; quyền cửa hàng áp dụng như các API kho khác. Phiếu chuyển nội bộ Phân phối → Xưởng vẫn tính vào kg đã giao của Phân phối.

[stock](../../../../../../../../frontend/src/features/stock/FEATURE.md)

Kiểm kê Phân phối nhận ngày kiểm kê từ popup (mặc định theo ngày kết thúc dự kiến hoặc tháng đang chọn). Khối lượng còn trong kho không được lớn hơn `tồn sổ − vụn nhôm` (chỉ điều chỉnh thiếu, không tạo tồn thừa). Backend cho phép kiểm kê trong cả tháng đang mở và tháng đã khóa (nhưng chặn tháng chưa mở, kỳ đã chốt và trường hợp kho đã có biến động sau ngày kiểm kê); các phiếu nhập/bán/sửa/đảo thông thường vẫn bị khóa tháng chặn.

Khi chưa có bản chốt năm hoặc tháng, kiểm kê lấy tồn trước điều chỉnh từ tồn sổ hiện tại và không lỗi vì ngày chốt trống. Nếu đã có bản chốt, chỉ loại các điều chỉnh phát sinh sau ngày chốt gần nhất để tránh trừ kiểm kê hai lần.

Rà soát 19/11: sửa phiếu nhập Phân phối sau khi đã bán một phần cho phép tổng nhập mới hợp lệ; dựng lại phiếu rồi kiểm tra tồn cuối trong cùng transaction, rollback nếu thiếu hàng. Test MySQL bảo vệ số đã thu, hạn sửa gốc, hai request thu đồng thời và đảo cặp nội bộ. Xem docs/audit-followup-20261119.md.

Audit b290e3c bổ sung ca MySQL: thanh toán đủ rồi retry không nhân đôi dòng tiền/biến động; phiếu hai loại đổi thứ tự, tăng lượng và rollback khi đổi sang loại không đủ tồn; tháng khóa từ chối tạo/sửa/xác nhận/hủy/đảo. Không đổi nghiệp vụ hoặc công thức kho.

20/11: đảo phiếu dùng chung requireWorkingDate cho từng đầu nội bộ, giữ khóa tháng đến commit. Khóa shop rồi các phiếu theo ID tăng dần để hai bên đảo cùng lúc không deadlock. Ngày phiếu đảo/biến động nằm ở ngày gốc trong tháng đang mở, còn ngày xác nhận/hủy/nhật ký là lúc thao tác thật. Test mô phỏng máy 2026 đảo phiếu 2025, chờ chốt tháng và đảo đồng thời từ hai đầu.

Pair ID được đọc hiện hành bằng FOR UPDATE và so với tập phiếu đã khóa. Nếu snapshot cũ thấy nháp chưa ghép cặp nhưng giao dịch khác vừa xác nhận nội bộ, trả lỗi yêu cầu tải lại trước khi ghi, không đảo riêng một đầu.


V69 chuẩn hóa nguồn phiếu nhập/bán ngoài về **Ghi từ sổ**, gồm phiếu cũ của Xưởng và Phân phối. Migration chỉ cập nhật cờ nguồn, giữ nguyên dòng hàng và giá vốn nhập tay đã có. Endpoint PUT /api/v1/stock-documents/{id}/payments/{paymentId}/date sửa ngày theo phạm vi sổ, cập nhật thanh toán và thu chi trong một giao dịch, ghi nhật ký ngày cũ/mới và tác giả. Không thay số tiền. Chỉ sửa khoản còn hiệu lực trong kỳ năm chưa chốt.

Phân phối sửa ngày thực trả qua `PUT /api/v1/suppliers/{id}/payments/{paymentId}/date`. Cập nhật ngày trên toàn bộ dòng chi của cùng lần trả trong một giao dịch và ghi nhật ký ngày cũ, ngày mới. Kiểm tra ngày phiếu nhập, ngày hiện tại, tháng đã mở, bản chốt tháng và bản chốt kỳ ở hai ngày. Giữ nguyên số tiền và phân bổ.

Danh sách phiếu bán của Xưởng và Phân phối có thể lấy đủ kết quả trong phạm vi kỳ đã chọn để phân trang ở giao diện. API vẫn giới hạn danh sách mặc định và thùng rác ở 500 phiếu.

V67 lưu khoản nhà cung cấp giảm khi trả nợ bên Phân phối trên từng dòng phân bổ. Tổng đã tất toán gồm tiền thực trả và khoản giảm. Sổ thu chi dùng số tiền thực trả.

Chi tiết phiếu nhập trả `supplierPaymentTotal` là tổng tiền thực trả của nhóm phân bổ cùng lần trả, cùng sổ.

Chốt sổ tháng Phân phối gọi lại luồng kiểm kê hao hụt để điều chỉnh từng cặp sản phẩm và loại nhôm trước khi lưu bản chốt tháng. Thao tác từ chối khi kho có biến động sau ngày chốt tháng.


Bộ lọc internal-history chỉ truy vấn phiếu nhập nội bộ đã xác nhận, chưa vào thùng rác của Xưởng. Chi tiết internalHistory chỉ đọc đúng loại phiếu và phạm vi sổ.
# Thanh toán nợ chuyển kỳ qua khóa tháng

`StockDocumentService.addPayment` nhận xác nhận riêng cho phiếu gốc trước ngày đầu kỳ đang chọn. Client cũ có thể bỏ trường xác nhận và giữ quy tắc ghi trong tháng mở. Khoản thu hoặc trả vẫn kiểm tra quyền cửa hàng, số còn nợ và ngày thanh toán; nhật ký ghi nhận xác nhận qua khóa tháng.

Danh sách chứng từ thường lấy giao giữa ngày lọc và kỳ đã chọn, kể cả chứng từ điều chỉnh dùng trong báo cáo hao hụt.

Profile `sqlite`: `StockDocumentService`, `DocumentSequenceService` và `StockController` hỗ trợ chạy trực tiếp trên SQLite (`INSERT OR IGNORE`, `ON CONFLICT (...) DO UPDATE`, bỏ khóa hàng `FOR UPDATE`/`FOR SHARE`, phép tính thập phân chính xác qua `decimal_*`, và ghi đúng scale cho cột `DECIMAL_TEXT`).

## Cập nhật audit SQLite 29/11/2026

- `StockDocumentService.preCountQuantity`: bổ sung điều kiện `d.reversal_of_document_id IS NULL` khi trừ các điều chỉnh kiểm kê trước đó, tránh việc phiếu đảo bán (`ADJUSTMENT_IN`) làm giảm sai tồn cơ sở khi kiểm kê Phân phối.
- `GlobalExceptionHandler`: ánh xạ `ConcurrencyFailureException` (`CannotAcquireLockException` từ `SQLITE_BUSY`/`SQLITE_LOCKED`) sang HTTP `503 DATABASE_BUSY` với thông báo tiếng Việt rõ ràng thay vì HTTP 500. Có ca kiểm thử `SqliteConcurrencyAndIdempotencyTest`.

Đã gỡ luồng tạo phiếu đối ứng và chặn lập, sửa nháp hoặc xác nhận giao dịch nội bộ ở cả hai sổ. Các phiếu nội bộ đã xác nhận vẫn dùng được cho lịch sử, báo cáo và đảo cặp nếu có sai sót.

Cước phiếu nhập nhà cung cấp tạo một khoản chi cùng giao dịch xác nhận, cập nhật khi sửa phiếu và hủy khi đảo phiếu. Khoản này tách khỏi công nợ tiền hàng.

Danh mục nhà cung cấp theo shop cho phép gắn nhà cung cấp đã lưu trên phiếu mới và gắn thủ công phiếu cũ. Chi tiết tổng hợp tiền hàng và khoản thanh toán đã xác nhận, hiển thị cước riêng.

Hồ sơ nhà cung cấp cho sửa tên, điện thoại, ghi chú trong cùng cửa hàng và giữ liên kết theo ID. Chi tiết phiếu của nhà cung cấp trả khối lượng cơ sở theo kg.

Trả nợ nhiều phiếu bên Phân phối phân bổ lần lượt cho phiếu đã chọn từ ngày nhập cũ đến mới. Mỗi phần trả ghi một khoản chi liên kết phiếu. Lịch sử gom các phần theo mã lần trả, kiểm tra lại dư nợ trong giao dịch và chống ghi trùng khi gửi lại cùng mã. Ngày trả dùng quy tắc tháng mở hiện có. Các khoản thuộc một lần trả chung giữ cùng ngày, nên chỉnh ngày riêng từ một phiếu bị chặn.

Mỗi khoản phân bổ lưu người trả và người thu trong diễn giải của khoản chi. Thao tác bổ sung tên cho lần trả chung thiếu thông tin cập nhật diễn giải của tất cả các khoản phân bổ trong cùng giao dịch và ghi nhật ký thay đổi.

Dòng phiếu nhập có pricingBasis LINE lấy số tiền hàng từ giá trị yêu cầu, lưu thành tiền chính xác và tính đơn giá theo kg riêng. Cước không tham gia phép tính.

API nhập bán theo tháng lưu tất cả dòng trong một giao dịch. Các phiếu cùng khách, cùng tháng và dùng ngày giao riêng. Phân phối xác nhận cả đợt, Xưởng lưu ở trạng thái nháp.

API nhập kho theo tháng lưu cả đợt trong một giao dịch. Phiếu nhập ngoài lưu nháp ở cả hai cửa hàng và giữ ngày nhập, từng dòng khối lượng và cước của từng phiếu. Xưởng có thể gửi cả đợt nhập nội bộ. Mỗi phiếu nhập nội bộ xác nhận cùng phiếu xuất đối ứng ở Phân phối.

Xưởng và Phân phối có thể xác nhận hàng loạt phiếu nhập nháp. Thao tác dùng cùng nghiệp vụ xác nhận từng phiếu để cập nhật tồn kho và ghi cước theo phiếu. Cả đợt nằm trong một giao dịch và được hoàn tác nếu bất kỳ phiếu nào lỗi.

Phiếu bán ngoài Xưởng dùng đơn vị giá KG có thể nhập đơn giá riêng từng dòng. Thành tiền tính theo kg của dòng nhân đơn giá đã nhập.

Xác nhận nhiều phiếu bán nháp dùng quy tắc xác nhận từng phiếu trong cùng một giao dịch. Nếu một phiếu không hợp lệ, cả đợt không được ghi.

Danh sách chứng từ trả thêm `quantityKg` từ tổng khối lượng quy đổi của các dòng.

Lô mua lại dùng dòng phiếu nhập gốc. Số kg khả dụng bằng tồn lúc bắt đầu theo dõi trừ lượng dùng trên phiếu bán xác nhận còn hiệu lực. Xác nhận kiểm tra tổng kg theo lô trong giao dịch. Đảo phiếu bán hoàn lượng khả dụng. Giá vốn tham chiếu hỗn hợp lấy chi phí của từng nguồn chia kg giao. Giá tham chiếu thường loại lô mua lại. Phiếu nháp, bù trừ và đối chiếu tồn lô không phát sinh thêm giao dịch tiền.

API sửa lần thu Phân phối cập nhật thông tin trên các khoản phân bổ, dòng Thu chi và tiền trả trước cùng lần thu trong một giao dịch. Khi đổi tiền của lần thu gắn một hóa đơn, hệ thống giữ khoản giảm nợ và tính lại trạng thái thanh toán.
