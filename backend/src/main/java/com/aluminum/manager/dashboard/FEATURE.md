# Tổng quan

Báo cáo cả kỳ Phân phối trả thêm tổng tiền thực thu theo ngày giao dịch và khối lượng hao hụt kiểm kê theo kg.

Đọc tài liệu này trước khi sửa code trong thư mục; cập nhật cùng thay đổi.

## Chức năng hiện có

Tháng và bản chốt tháng có khóa theo sổ, mã kỳ và tháng dương lịch. Hai kỳ nối nhau giữa tháng có trạng thái riêng. Kỳ mới phải bắt đầu ngày sau bản chốt gần nhất của sổ; chỉ được có một kỳ đang mở. Một kỳ mở cũ có kỳ sau được lọc chậm nhất đến ngày trước mốc kỳ sau.

`GET /api/v1/dashboard/year-periods` trả các kỳ đã lưu của sổ đăng nhập theo ngày bắt đầu, gồm kỳ cũ đã chốt. Khóa `year` giữ nguyên để tra cứu dữ liệu cũ và không cần khớp năm dương lịch của ngày đầu kỳ.

Thanh toán nợ cũ trên màn Công nợ có thể xác định kỳ từ ngày thực tế nếu yêu cầu không gửi năm làm việc. Các kiểm tra tháng và kỳ đã chốt vẫn áp dụng.

`requireConfirmedCarryoverPaymentDate` cho phép khoản thanh toán nợ chuyển kỳ được xác nhận riêng trong tháng đã khóa, vẫn kiểm tra tháng đang chọn và kỳ năm chưa chốt. `requireInventoryCountDate` cho phép kiểm kê tồn kho và chốt sổ tháng Phân phối ghi điều chỉnh trong cả tháng đang mở lẫn tháng đã khóa, miễn kỳ năm chưa chốt và tháng đã từng mở; phiếu nghiệp vụ thông thường vẫn bị chặn ở tháng đã khóa.

`POST /api/v1/dashboard/month-reopen` mở lại tháng đã khóa của sổ hiện tại trong kỳ năm chưa chốt, kể cả khi tháng sau đang mở. API từ chối khi có bản chốt tháng, năm hoặc Phân phối từ tháng đó trở đi. Các quy tắc riêng về sửa phiếu và mở lại kỳ lương tiếp tục được kiểm tra ở luồng nghiệp vụ.

Khi mở tháng, tháng còn trạng thái mở thuộc kỳ năm đã chốt không chặn kỳ mới. Nếu một tháng của kỳ chưa chốt còn mở, thông báo ghi rõ tháng cần khóa.

`DashboardService` tổng hợp doanh thu, tiền thu, chi phí, kho và biểu đồ; phân phối không tính tiền công. Xưởng sử dụng quyết toán năm cho lãi. `GET /api/v1/dashboard/distribution-year-report?year=...` tổng hợp báo cáo quyết toán cả năm cho Phân phối (doanh thu, thực thu, công nợ, tồn đầu/cuối, giá vốn & hao hụt, chi phí hoạt động và lãi cả năm) cả trước và sau khi bấm Chốt năm.
API trả `shrinkageValue` là thay đổi giá trị tồn do kiểm kê, tính theo lớp nhập ở thời điểm từng điều chỉnh. Giá vốn hàng bán trên báo cáo lấy `materialCost` trừ giá trị hao hụt. Nếu thiếu lớp giá để tách thì giá trị hao hụt chưa xác định.

`summary.purchaseKg` cộng kg từ phiếu nhập đã xác nhận trong đúng cửa hàng và khoảng ngày yêu cầu, gồm các phiếu nhập nội bộ.

`summary.purchaseAmount` giữ tổng phiếu nhập gốc. `externalPurchaseAmount` chỉ cộng phiếu nhập ngoài đã xác nhận của sổ hiện tại. Cả hai sổ đọc `internalTransferAmount` từ `stock_documents.total_amount` của phiếu xuất nội bộ Phân phối đã xác nhận theo `document_date`. Phiếu nhận liên kết có cùng ngày. Khi đảo, phiếu gốc chuyển sang `CANCELLED`. `purchaseAfterInternalTransfer` lấy mua ngoài trừ chuyển nội bộ cho Phân phối. Quyết toán Phân phối dùng chung truy vấn tiền chuyển và giữ công thức hiện hành.

Tổng quan và biểu đồ theo kỳ gom tiền đã thu về **ngày lập phiếu bán** trong kỳ (mọi khoản trả đã ghi cho phiếu ấy); phần còn phải thu chỉ tính trên các phiếu bán trong kỳ, không kéo nợ kỳ khác vào. Phiếu nội bộ không tạo doanh thu/công nợ nhưng vẫn tính kg đã giao. `YearEndBalanceService` giữ bản chụp công nợ tại ngày chốt, còn Sổ Thu chi giữ ngày thực nhận tiền.

`YearEndBalanceService` lưu bản chụp tồn kho, phải thu, phải trả và lãi khi chốt năm. Công nợ chỉ gồm phiếu ngoài, tính đến trước ngày đầu năm sau; thanh toán nợ cũ sau đó không tính lãi lần hai.

`GET /api/v1/dashboard/year-period?year=...` trả ngày đầu/cuối kỳ và các cờ `started`, `endSaved`, `closed` theo cửa hàng hiện tại. Kỳ đã chốt lấy bản chụp; kỳ đang làm việc lấy ngày bắt đầu đã lưu và ngày hiện tại theo giới hạn báo cáo, kể cả khi đã đặt ngày dự kiến. Trường `plannedEnd` trả mốc dự kiến riêng. Kỳ chưa bắt đầu chỉ trả khoảng 01/01–31/12 hoặc mốc sau kỳ trước làm gợi ý, không dùng khoảng này để tính số liệu.

`POST /api/v1/dashboard/year-period/start?year=...&from=...&name=...` lưu ngày bắt đầu và tên kỳ tùy ý trong `year_period_starts`. Trước bước này kỳ chưa bắt đầu, không lấy số liệu theo năm. Kỳ đang làm việc dùng ngày hiện tại làm mốc cuối tạm thời để tính doanh thu/chi phí từ ngày bắt đầu. `POST /api/v1/dashboard/year-period?year=...&from=...&to=...` lưu riêng ngày kết thúc dự kiến trong `year_period_drafts`. Chỉ chốt sau khi cả hai mốc đã lưu; khi chốt, khoảng ngày phải khớp hai mốc. Kỳ đã chốt không đổi được; kỳ sau phải bắt đầu ngay sau kỳ trước. Tên kỳ được phép ghi “Kỳ 02/2026–02/2027” thay vì buộc vào một năm dương lịch.

`GET /api/v1/dashboard/month-status` trả `NOT_OPEN`, `OPEN` hoặc `CLOSED`; `POST /month-open` mở tháng và `POST /month-close` khóa tháng. Bảng `shop_month_periods` lưu theo cửa hàng, kỳ làm việc và tháng dương lịch. Tháng đầu phải chứa ngày bắt đầu kỳ năm; mỗi tháng sau chỉ mở sau khi tháng trước đã khóa. Xưởng phải chốt kỳ công trước khi khóa tháng. Có thể đổi ngày kết thúc dự kiến sau khi mở hoặc khóa tháng. `requireWorkingDate` chỉ cho ghi vào tháng đang mở và, nếu request có `workingMonth`, chặn ngày ngoài tháng đang chọn. Khóa tháng không chốt năm hoặc xóa công nợ.

Lưu ngày bắt đầu không đòi người dùng đoán ngày kết thúc; nếu có mốc kỳ sau do dữ liệu cũ, chỉ kiểm tra hai ngày bắt đầu không chồng nhau. Quy tắc kết thúc sát kỳ sau được kiểm tra khi lưu ngày kết thúc.

Tham số `workingYear` chọn kỳ đang khóa theo cửa hàng. `requireWorkingDate` chặn phiếu trước kỳ đầu tiên, sau phạm vi làm việc, trong kỳ đã chốt và ngoài năm đang khóa. Phiếu kho và phiếu chi thủ công dùng chung quy tắc này; không xóa hoặc chuyển dữ liệu cũ.

Bản chụp lưu ngày bắt đầu/kết thúc kỳ do cửa hàng chọn. Nợ được tính đến hết ngày chốt; kỳ sau phải bắt đầu ngay ngày kế tiếp. Phân phối truyền tên năm chốt và khoảng ngày riêng; không cần chốt đúng 31/12. Không cần khóa tháng cuối trước khi chốt năm. Cần xử lý phiếu kho nháp trong khoảng chốt. Khoảng báo cáo tối đa 400 ngày để hỗ trợ năm âm lịch nhuận.

## Màn hình liên quan

[dashboard](../../../../../../../../frontend/src/features/dashboard/FEATURE.md)

Phân phối chỉ được chốt kỳ khi đã cân đủ từng SP/loại có biến động kho và lần cân mới nhất còn khớp tồn. Kiểm tra `distribution_inventory_count_evidence`: số cân, ngày cân, cả thời điểm tạo lẫn ngày nghiệp vụ của biến động sau kiểm kê, và các biến động sau ngày chốt. Không dùng tồn hiện tại để giả làm tồn quá khứ khi đã có giao dịch sau ngày chốt. Cần đối chiếu riêng dữ liệu lịch sử trước khi chốt.

Chốt sổ tháng tùy chọn tại /chot-so-thang độc lập với Khóa tháng. Bản chụp gồm kiểm kê nguyên liệu/vụn, tồn đầu/cuối, doanh thu ngoài, nhập, chuyển nội bộ ra, chi hoạt động và tiền công theo tháng để tính lãi quản trị tháng. Snapshot đã lưu không đổi theo giao dịch mới; muốn ngăn ghi thêm phải Khóa tháng. Chưa có thao tác ghi đè/mở lại snapshot. Popup ngày cuối tháng theo ngày máy, rộng 60vw; trạng thái nhắc lưu theo cửa hàng/tháng.

Xưởng tính kg nhập/giao theo từng loại trong phần tháng thuộc kỳ đã chọn. Tồn đầu tháng lấy từ bản chốt liền trước nếu có. Nếu cách quãng, cộng phát sinh đến đầu tháng từ bản kiểm kê gần nhất trong kỳ hoặc từ tồn đầu kỳ. Cùng số liệu được dùng để kiểm tra giới hạn số cân.

## Cập nhật rà soát 19/11/2026

Xem `docs/audit-progress-20261119.md` để biết thay đổi và giới hạn kiểm thử. Sổ tháng định giá tồn theo lớp nhập mới nhất, không FIFO; tiền công/phụ cấp/khấu trừ theo tháng. Ứng lương mới có lịch sử ngày, tiền và ghi chú, ghi chi thực tế và trừ thực lĩnh; số ứng tổng cũ không được tự gán ngày. Báo cáo thiếu giá vốn không hiển thị lợi nhuận giả bằng cách coi giá vốn là 0. Các bài MySQL phải dùng cấu hình thử riêng, không thay đổi database thật.

Lãi chốt Phân phối loại giá chuyển nội bộ ra khỏi chi phí hàng do Phân phối chịu, không cộng thành doanh thu. Có test MySQL đối chiếu nhập 10t, chuyển 2t, bán ngoài 2t, tồn 6t.

## Tồn cuối chuyển sang đầu kỳ theo từng loại

GET /api/v1/dashboard/opening-inventory?year=...&month=... trả nguyên liệu đầu kỳ theo từng loại, ngày bắt đầu và ngày chốt nguồn. Bỏ month để xem đầu kỳ năm. Tồn đầu kỳ là bản đọc của lần chốt kết thúc ngay ngày trước đó; không tạo phiếu nhập, không ghi stock movement và không cộng kho lại khi reload. Nếu cùng ngày có bản chốt tháng và năm, lấy bản năm một lần. Bản tháng còn giữ vụn theo loại; vụn năm vẫn theo tổng kiểm kê hiện có, không tự chia vào loại.

V42 thêm year_end_inventory_categories, lưu kg và tên từng loại nguyên liệu trong cùng transaction chốt năm. Bản chốt cũ chỉ dùng chi tiết/historical movements khi tổng khớp; thiếu dữ liệu phải hiện thông báo cần đối chiếu, không tự chia tổng kg hoặc coi thiếu dữ liệu là 0. Không tự chạy migration vào database thật để test.

## Chốt tháng chỉ nhập khối lượng

Form chỉ nhập kg nguyên liệu còn tồn; kg vụn là tùy chọn, bỏ trống thì tháng đó tạm ghi0. Không nhập giá trị vụn hoặc tiền tồn đầu tháng. Tồn đầu tháng hiển thị dạng text, server lấy từ bản chốt liền trước và không dùng số tiền do client tự nhập. Thiếu giá trị tồn đầu hoặc có vụn chưa định giá thì vẫn lưu kiểm kê nhưng chưa hiển thị lãi tháng đầy đủ. Các thẻ tiền có border, padding20px và lưới responsive. Kiểm kê năm độc lập, được nhập lại vụn thực tế khi chốt năm; không cộng dồn snapshot tháng vào tồn năm.

Nếu đã nhập kg vụn nhưng chưa có giá trị, endingValue và profit tháng để null; kg vẫn lưu và chuyển theo loại, không biến giá trị vụn chưa biết thành0 ở tháng sau. Đã kiểm tra74 unit test,6 ca MySQL liên quan và build frontend. Không kiểm thử UI trực quan trong lượt này.

Audit b290e3c: kiểm tra ngày ghi phiếu giữ khóa đọc dòng tháng đến hết transaction; khóa tháng lấy khóa ghi trước khi kiểm tra phiếu nháp. Nhờ đó không thể khóa tháng xen giữa kiểm tra ngày và ghi phiếu. Không đổi quy tắc khóa/chốt tháng hoặc năm. StockLifecycleMysqlIT bổ sung test đồng thời cho trường hợp này, chuyển tồn tháng12 sang tháng1 với loại đã đổi tên/ngừng dùng và cô lập hai sổ.

Audit b361221: transaction ghi ngày nghiệp vụ giữ khóa đọc dòng shop, dùng chung với khóa ghi của snapshot tháng/chốt năm. closeDistribution lấy khóa ghi trước khi đọc tổng. Guard đọc hiện hành bản chốt năm (FOR SHARE) để snapshot REPEATABLE READ được tạo trước đó không che mất kỳ vừa chốt. Test hai transaction bảo vệ cả writer trước close và close commit trước bước kiểm tra của khoản thu; không đổi ngày chốt, công thức hoặc snapshot lịch sử.

Nếu nhập ngày đầu kỳ không sát kỳ trước, thông báo trả rõ ngày chốt kỳ trước và ngày hợp lệ kế tiếp theo dd/MM/yyyy, kể cả giao tháng/năm. Dùng cùng thông báo cho lưu ngày đầu và kiểm tra khoảng chốt.


Sửa riêng ngày thanh toán cho phép ngày trong tháng đã mở hoặc đã khóa của kỳ năm còn mở. Thao tác giữ khóa kiểm tra kỳ, không mở lại tháng và không sửa ngày lập phiếu.

POST /api/v1/dashboard/monthly-book/reconcile dùng cho Phân phối, nhận số cân theo cặp sản phẩm và loại nhôm. Tháng đã mở hoặc đã khóa trong kỳ năm chưa chốt đều dùng được miễn kho không có biến động sau ngày cuối tháng. Dùng cùng giao dịch để điều chỉnh kho rồi lưu bản chốt. Kiểm kê còn hiệu lực và khớp số cân giữ nguyên chứng cứ hao hụt, không tạo điều chỉnh lần nữa. API bản chốt cũ vẫn lưu snapshot riêng. Chốt năm không yêu cầu bản chốt tháng.

POST /api/v1/dashboard/distribution-close/reconcile nhận `items` kiểm kê theo cặp sản phẩm và loại nhôm. Số cân được ghi theo ngày chốt và nằm cùng giao dịch với bản chốt.

Lãi kỳ Phân phối cộng doanh thu bán hàng và doanh thu phế liệu xác nhận ghi riêng của chính sổ, trừ giá vật tư theo tồn đầu/cuối kỳ, tiền mua và chi phí hoạt động. Chi phí công thợ không tham gia công thức. Phiếu phế liệu đã ghi như phiếu bán thuộc doanh thu bán hàng. Khoản thu khác không tự chuyển thành doanh thu phế liệu.


DELETE /api/v1/dashboard/year-period xóa mốc đầu và cuối dự kiến của kỳ chưa sử dụng thuộc sổ hiện tại. Kiểm tra ngày đầu đã xác nhận, tháng, chứng từ, thu chi và kiểm kê trước khi xóa. Kỳ đã chốt bị từ chối.


Ngày bắt đầu bị khóa sau khi đã mở tháng. Ngày kết thúc dự kiến có thể đổi trước chốt nếu không loại tháng đã mở hoặc chứng từ, thu chi đã ghi trong kỳ.
`POST /api/v1/dashboard/year-reopen` mở lại bản chốt năm của sổ hiện tại để sửa kiểm kê. Giữ dữ liệu kiểm kê và chứng từ, ghi nhật ký số dư trước khi mở lại. Từ chối khi đã chốt sổ tháng chứa ngày chốt năm, đã có bản chốt kỳ sau, hoặc kho Phân phối đã có biến động sau ngày chốt. Tổng quan đọc được kỳ đang mở dài hơn 400 ngày.

Kiểm tra ngày đặt lịch lễ tương lai cho phép tháng chưa mở trong kỳ đang làm việc và kiểm tra ngày kết thúc dự kiến nếu có.

Bản xem trước Chốt sổ tháng Phân phối trả stockAtClose theo cặp sản phẩm–loại tại mốc cuối tháng và reconciliationBlock khi không đủ điều kiện điều chỉnh.

Profile `sqlite`: `DashboardService`, `YearEndBalanceService`, `MonthlyBookController`, `MonthlyInventoryValuation` và `InventoryCarryoverService` dùng `SqlDialect` và các hàm thập phân `BigDecimal` (`decimal_sum`/`decimal_compare`/`decimal_max`/LIFO chính xác bằng `BigDecimal`), bỏ khóa hàng `FOR UPDATE`/`FOR SHARE`, dùng `ON CONFLICT (...) DO UPDATE` và chuẩn hóa mốc ngày/giờ mà không làm thay đổi công thức nghiệp vụ.

Khi chuyển khỏi tháng đang mở, Tổng quan cho phép khóa rồi chuyển, chuyển và giữ tháng mở, hoặc ở lại. Chốt kỳ yêu cầu khóa các tháng đã mở hoặc có phát sinh trong khoảng kỳ. Tháng chưa mở và trống được bỏ qua.

Tổng quan và sổ tháng Xưởng trừ giảm nợ đã xác nhận khỏi doanh thu theo ngày ghi thu.
Doanh thu dịch vụ được tính khi chốt tháng và được xem là phát sinh khi kiểm tra tháng cần khóa để chốt kỳ.
