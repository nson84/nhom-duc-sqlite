# Phạm vi MVP

Hai kỳ liên tiếp cùng tháng dương lịch có trạng thái khóa tháng và bản chốt riêng. Cùng một sổ chỉ có một kỳ đang làm việc và kỳ kế tiếp bắt đầu đúng ngày sau bản chốt gần nhất. Ngày thu hoặc trả nợ được kiểm tra theo kỳ chứa ngày thanh toán.

Khách có thể thanh toán hết số nợ của nhiều hóa đơn trong một đợt. Bộ lọc theo ngày lập phiếu quyết định các hóa đơn được chọn, ngày thực nhận tiền quyết định tháng ghi Thu chi. Nếu có phiếu sai khách, sai quyền hoặc số nợ thay đổi, cả đợt phải hoàn tác. Biên nhận đã thu dùng VietQR tài khoản nhận không điền số tiền nếu cửa hàng đã cấu hình.

Trong cùng một sổ, tra tên khách và kiểm tra trùng tên dùng cùng quy tắc so sánh, bỏ qua khác biệt hoa thường và dấu thanh. SQLite V49 dừng nâng cấp nếu dữ liệu cũ có tên xung đột và giữ nguyên các hồ sơ cùng phiếu liên quan.

Sau mỗi lần sao lưu thành công, ứng dụng giữ 50 bản `.ndbak` gần nhất của database hiện tại trong thư mục đang cấu hình trên máy. Trên R2, giữ một bản mới nhất cho mỗi ngày theo giờ Việt Nam, tối đa 50 ngày có sao lưu. So sánh thời điểm tạo của cả bản trên máy và bản trên R2. Chỉ dọn bản cũ cùng manifest khi lượt tải không có lỗi và các bản cần giữ đã qua kiểm tra trên R2.

Tổng quan có chế độ theo tháng và từ ngày bắt đầu kỳ đến hôm nay hoặc tới ngày chốt với kỳ đã đóng. Bảng lãi gộp hóa đơn ở hai sổ nhóm theo ngày lập phiếu hoặc tháng, tính doanh thu bán ngoài trừ giá vốn vật tư trước các khoản chi hoạt động và tiền công.

Tổng quan Phân phối lấy tiền nhập từ NCC trừ tiền chuyển Xưởng trong khoảng lọc, kể cả khi chênh lệch âm. Xưởng hiển thị tiền nhận nội bộ và mua từ NCC riêng. Hai sổ dùng giá trị phiếu xuất nội bộ Phân phối đã xác nhận và ngày lập phiếu. Phân phối có thể khởi tạo từ phiếu xuất và Xưởng có thể khởi tạo từ phiếu nhập, mỗi lần xác nhận ghi đúng một cặp phiếu. Khi đảo, cặp phiếu gốc bị hủy và chỉ tiêu về lại kỳ gốc.

Admin có thể khôi phục về bản trống trên desktop sau khi xác nhận. Thao tác cần bản sao bảo vệ cục bộ hợp lệ và SQLite mới từ các migration hiện hành.

Thu chi và Báo cáo cho phép xem toàn bộ khoảng ngày của kỳ đang mở, kể cả khi kỳ kéo dài quá 400 ngày.

Bán hàng của Xưởng và Phân phối có thể xem từng tháng hoặc cả kỳ đã chọn. Bộ lọc danh sách độc lập với tháng làm việc dùng khi lập phiếu.

Bán hàng Xưởng hỗ trợ nhập nhiều phiếu cho nhiều khách với một ngày giao chung. Mỗi phiếu có đơn giá, dòng hàng và tổng thanh toán riêng. Có thể sao chép từng dòng trong phiếu và nhập tên sản phẩm mới. Khi tạo phiếu, người dùng xác nhận thêm các sản phẩm còn thiếu trước khi lưu cả đợt. Hệ thống tạo các phiếu nháp độc lập trong cùng một lần lưu. Xác nhận thành công chuyển bộ lọc danh sách về Tất cả.

Bảng đối chiếu nợ Phân phối in phiếu bán ngoài đã xác nhận và từng lần trả trong cả kỳ. Mỗi tháng dùng ngày lập phiếu cho tiền hàng và ngày thực nhận cho tiền trả. Số còn nợ hoặc tiền trả dư chuyển tiếp sang tháng sau. Dòng giảm giá trên phiếu chỉ in từ 10.000 đ trở lên. Tổng tiền hàng và số dư vẫn tính sau mọi khoản giảm giá.

Bảng kê nợ Xưởng cũng chuyển số dư qua từng tháng trong khoảng in. Phí dịch vụ, giảm nợ và bù trừ được trình bày theo ngày phát sinh. Ngưỡng in dòng giảm giá trên phiếu là 10.000 đ, cùng quy tắc với Phân phối.

Bản in công nợ hai sổ chỉ hiển thị từng khoản giảm nợ khi lớn hơn 50.000 đ. Công nợ và số dư chuyển tháng luôn trừ đủ các khoản giảm nợ đã ghi nhận.

Một máy Windows, hai sổ Xưởng và Phân phối; các vai trò Admin, Xưởng và Phân phối. Phần mềm quản lý sản phẩm, phiếu nhập/bán, khách mua, nhân sự xưởng, thu chi, báo cáo và sao lưu. Admin chỉ quản lý Sao lưu và Cài đặt; phân phối do chủ quản lý, không có nhân viên hay tiền công.

Màn xác nhận mật khẩu sau lần đầu hoặc reset cho phép dùng lại mật khẩu hiện tại. Backend chỉ xóa cờ bắt buộc sau khi xác thực mật khẩu hiện tại thành công; nếu dùng cùng mật khẩu thì hash không đổi.

Khi chạy dev bằng `scripts/dev-backend.ps1`, ba tài khoản vận hành mới dùng mật khẩu thử `123456` và có thể đăng nhập ngay. Khi phục hồi bản sao lưu có đủ tài khoản, giữ mật khẩu và cờ đổi mật khẩu theo bản sao lưu.

Web trên máy dùng cùng backend loopback 127.0.0.1:18080 với desktop. Launcher kiểm tra tên database theo hồ sơ desktop, dừng khi sai hồ sơ hoặc backend không sẵn sàng. Chế độ kiểm thử riêng cần truyền rõ đường dẫn SQLite.

Mỗi lần mở desktop, sau khoảng 30 giây tạo một bản backup kể cả khi backend đã chạy sẵn. Khi desktop đóng bình thường, tạo một bản cuối và đợi thử đồng bộ R2; backend dùng chung được giữ chạy. Ngoài ra backend tự sao lưu theo tần suất đã cấu hình. Lỗi mạng giữ bản local và được thử lại khi backend còn chạy hoặc lần chạy sau.

Bản SQLite-only không cung cấp script reset dữ liệu nghiệp vụ cũ. Không chạy các lệnh reset trên cơ sở dữ liệu đang sử dụng; kiểm thử với database riêng.

Phiếu mới dùng Nhôm chung. Phiếu nhập và bán Phân phối tự dùng mã hàng Nhôm chung. Phiếu bán Xưởng chọn thành phẩm trong danh mục. Phiếu đã lưu giữ sản phẩm và loại nhôm lịch sử. Phiếu bán Phân phối ghi từng cục và áp dụng giá chung theo cân. Phiếu bán Xưởng hỗ trợ giá trọn sản phẩm hoặc đơn giá chung theo tổng khối lượng.

## Đã khóa

- Đơn vị tồn cơ sở là duy nhất. Mỗi dòng phiếu lưu số lượng bán, đơn vị, hệ số và số lượng cơ sở tại thời điểm giao dịch.
- Hệ số bằng 0 bị từ chối. Không suy đoán hệ số khi chưa có số đã kiểm.
- Phân phối quản lý tồn liên tục và không cho tồn âm. Xưởng quyết toán nhôm theo kiểm kê cuối năm; phiếu bán thành phẩm không trừ tồn từng ngày.
- Phiếu nháp không đổi tồn. Phiếu nhập/bán thường đã xác nhận được sửa trong 24 giờ từ lúc xác nhận, không đổi hạn gốc và không giảm tổng dưới số đã thanh toán. Phiếu nội bộ phải đảo cả cặp trước khi lập lại; mỗi phiếu chỉ đảo một lần. Tháng/năm đã khóa từ chối sửa hoặc đảo.
- Phiếu nháp chỉ lưu trên thiết bị, chưa đủ điều kiện ghi vào database, không có trong backup/R2. Giao diện phải cho xem và xóa nháp kể cả khi đang chọn kỳ khác; cần hoàn thành và lưu vào database trước khi chuyển/mất máy.
- Thùng rác chỉ nhận phiếu **đã hủy** hoặc phiếu **đã xác nhận và đã đảo**. Phiếu nháp phải **hủy nháp** trước; không chuyển thẳng từ nháp vào thùng rác. Phiếu đã hủy trong thùng rác giữ tối đa 90 ngày rồi xóa cứng (nếu không ràng buộc kho/thu); phiếu đã đảo chỉ ẩn danh sách, không xóa cứng.
- Phân phối theo dõi tồn tổng theo số lượng, không tự tính giá vốn khi xuất từng phiếu. Xưởng tính chi phí nhôm năm bằng giá trị đầu năm + nhập trong năm - giá trị kiểm kê cuối năm.
- Phân phối giữ lịch sử giá nhập chuẩn theo ngày và snapshot trên dòng phiếu để tra cứu giá nhập. Giá tham khảo không thay đổi giá thực tế của phiếu nhập. Phiếu bán xưởng có thể gắn dòng phiếu nhập làm giá nhôm tham chiếu; không dùng giá đó làm giá vốn hằng ngày.
- Trong danh mục, nhập hoặc sửa giá nhập chuẩn theo tấn và giá bán kg, tạ, tấn ở form loại nhôm. Lịch sử lưu cả bốn mức khi tạo loại hoặc đổi giá. Có thể áp dụng lại bộ giá đã lưu đầy đủ kể từ hôm nay.
- Nhập tay đơn giá thực tế trên phiếu nhập theo kg, tạ hoặc tấn. Giá được lưu trên phiếu.
- Cả Xưởng và Phân phối trừ 500 đ khỏi tổng tiền hàng trên form phiếu nhập khi tổng còn lẻ đúng 500 đ so với nghìn đồng. Form nhiều ngày chỉ trừ một lần. Đơn giá, tiền từng dòng và cước vận chuyển giữ theo số đã nhập.
- Khi lưu phiếu bán ở Xưởng hoặc Phân phối, nếu tổng thanh toán sau giảm giá còn lẻ đúng 500 đ so với nghìn đồng thì trừ 500 đ vào tổng thanh toán. Một form lập nhiều phiếu áp dụng phần trừ một lần trên tổng cả đợt.
- Mỗi phiếu nhập là một đợt; phiếu bán xưởng ghi khối lượng thành phẩm thực giao và khách mua. Báo cáo năm cộng kg theo khách và toàn xưởng; phiếu bán xưởng mới không trừ tồn kho theo ngày.
- Phiếu nhập ngoài và phiếu bán tự ghi nguồn **Ghi từ sổ** ở cả hai sổ. Ngày giao dịch được nhập riêng trên phiếu.
- Cuối năm cân nguyên liệu theo loại nhôm. Giá trị nguyên liệu được phân bổ vào các dòng nhập đã xác nhận, chưa đảo, theo thứ tự mới nhất trước; thiếu thì lấy tiếp dòng cũ. Nếu lịch sử nhập không đủ kg, hiện hệ thống báo lỗi và chưa có màn nhập lớp tồn đầu kỳ theo loại. Các nhóm phế liệu chưa bán, hàng đang làm, thành phẩm chưa bán lưu kg và giá trị riêng.
- Hao hụt ước tính = kg đầu năm + kg nhập − kg thành phẩm bán − kg phế liệu bán − kg cuối năm. Vụn chưa được ghi bán hoặc kiểm kê có thể nằm trong phần chênh lệch này.
- Lãi quản trị xưởng ước tính = doanh thu thành phẩm + doanh thu phế liệu − (giá trị đầu năm + tiền nhập − giá trị cuối năm) − lương xưởng − chi phí khác. Doanh thu và tiền thực thu được hiển thị riêng; chuyển nội bộ không cộng vào doanh thu ngoài trong báo cáo gộp.
- Phân phối ghi nước, bánh cho đội giao hàng, bảo trì và chi phí nhỏ vào chi phí hoạt động trong Thu chi; không tạo nhân viên hay phiếu chi lương cho phân phối.
- Form phiếu chi thủ công của cả Xưởng và Phân phối dùng năm lựa chọn: điện, ăn mỗi ngày, nước và bánh kẹo giữa giờ, vật tư máy móc, sửa chữa/thay thế/bảo dưỡng. Bốn khoản đầu thuộc chi phí hoạt động, khoản sửa chữa thuộc bảo trì; chi trả phiếu nhập vẫn ghi trên phiếu nhập để tránh trùng.
- Doanh thu, tiền thực thu và chi phí hoạt động là ba số khác nhau. Tiền nhập hàng chưa bán không phải chi phí kỳ.
- Kỳ quyết toán là khoảng ngày do từng cửa hàng chọn, có thể ngắn hơn năm hoặc đi qua 31/12. Tổng quan là nơi đổi kỳ làm việc. Các màn nghiệp vụ và bản in lấy kỳ đó theo ngày thực tế. Kỳ sau bắt đầu ngay sau ngày chốt kỳ trước. Tồn và công nợ chuyển tiếp theo chứng từ gốc. Thu hoặc trả nợ cũ sau ngày chốt không tính lãi lần hai. Tiền công tháng thuộc kỳ chứa ngày cuối tháng.
- Tháng là kỳ làm việc chính nằm trong kỳ năm: chọn tháng và bấm Mở tháng trước khi ghi phiếu. Mọi màn nghiệp vụ theo ngày dùng phần giao của tháng và kỳ năm; ví dụ năm bắt đầu 18/02 thì tháng đầu tính từ 18/02. Khóa tháng khóa ghi/sửa chứng từ của tháng đó và chỉ sau đó mới mở tháng tiếp; Xưởng phải chốt kỳ công trước. Phiếu thanh toán nợ cũ ghi vào tháng nhận/trả thực tế đang mở. Có thể chốt năm khi tháng cuối vẫn mở. Cần xử lý phiếu kho nháp trong khoảng chốt.
- Có thể mở lại tháng đã khóa trong kỳ chưa chốt để chỉnh chứng từ, kể cả khi tháng sau đang mở. Từ chối mở lại nếu có bản chốt sổ từ tháng đó trở đi. Sau khi chỉnh xong có thể khóa lại tháng đó.
- Tháng cuối còn mở trong kỳ năm đã chốt không chặn mở tháng đầu kỳ mới. Tháng đang mở trong kỳ chưa chốt vẫn phải khóa trước khi mở tháng khác.
- Có thể mở lại bản chốt năm Xưởng hoặc Phân phối để sửa kiểm kê và chốt lại. Ghi nhật ký số dư cũ. Từ chối khi đã có bản chốt phụ thuộc hoặc Phân phối có biến động kho sau ngày chốt.
- Với nợ chuyển kỳ, ngày thực thu hoặc thực trả quyết định tháng ghi sổ. Chọn ngày ngay trên form, độc lập với tháng đang xem ở Tổng quan. Nếu tháng đã khóa trong kỳ năm còn mở, xác nhận một lần để ghi khoản thanh toán. Thao tác giữ trạng thái khóa và bản chốt kiểm kê, cập nhật Thu chi và công nợ, đồng thời ghi nhật ký.
- Sổ Thu chi lọc và cộng tiền theo ngày nhận/trả thực tế. Khoản trả cho hóa đơn cũ không xuất hiện trong Sổ Thu chi của tháng lập hóa đơn; báo cáo công nợ vẫn gắn khoản trả với hóa đơn gốc.
- Ngày thu hoặc trả trên phiếu bán và phiếu nhập phải từ ngày lập phiếu trở đi. Khoản cũ lệch ngày được đánh dấu để người dùng đối chiếu trước khi sửa.
- Ngày thanh toán gợi ý là ngày lập phiếu hoặc ngày đầu khoảng làm việc đang mở nếu phiếu lập trước khoảng đó. Có thể đổi sang ngày thực thu hoặc trả.
- Phiếu bán mới ưu tiên ngày hôm nay trong kỳ đang mở. Khi nhập kỳ cũ, ngày gợi ý lấy từ phiếu bán vừa tạo trong cùng kỳ hoặc phiếu bán đã xác nhận trong danh sách, nếu có.
- Ngày bắt đầu và kết thúc kỳ chưa chốt được lưu bằng hai thao tác riêng cho từng sổ, từng tên năm. Sau khi lưu ngày bắt đầu, số liệu kỳ được tính từ ngày đó đến hiện tại. Ngày kết thúc dự kiến có thể đổi trước khi chốt và không giới hạn dữ liệu đang làm việc; chốt là bước xác nhận riêng sau kiểm kê. Tổng quan, Thu chi, Báo cáo, kiểm kê Xưởng và Sổ cuối năm dùng cùng khoảng kỳ; kỳ đã chốt không đổi ngày. Tên kỳ là chuỗi tùy ý, chẳng hạn “Kỳ 02/2026–02/2027”. Mã kỳ cũ được dùng để tra cứu nội bộ.
- Tăng ca chỉ tính khi đã duyệt. Kỳ công đã chốt không đổi theo hồ sơ mới.
- Đơn giá tăng ca theo từng bản ghi là tùy chọn; nếu bỏ trống, dùng mức cấu hình hiệu lực vào ngày công. Thành tiền bằng số giờ nhân đơn giá đã chọn và được lưu cùng bản ghi.
- Tăng ca có hai cách tính: theo giờ (số giờ nhân đơn giá giờ) hoặc theo buổi (mỗi bản ghi đúng một buổi nhân đơn giá buổi). Mức giờ và mức buổi được cấu hình riêng theo lịch sử mức công của từng nhân viên. Kỳ lương cộng tiền tăng ca đã duyệt; tổng giờ chỉ gồm phần tính theo giờ.
- Sổ cuối năm Phân phối in phiếu xuất nội bộ trong kỳ. Bản in bên Xưởng bỏ mục nhập nội bộ. Giá chuyển nội bộ không thành doanh thu, tiền thu, nợ khách hoặc nợ nhà cung cấp.
- Tồn kho Xưởng hiện tại cộng kg nhập đã xác nhận từ cả phiếu nội bộ và phiếu nhập ngoài, kể cả phiếu trước ngày đầu kỳ đang xem. Mỗi biến động từ phiếu chuyển có nhãn “Nội bộ”. Chỉ số nhập trong kỳ vẫn lọc theo ngày phiếu của kỳ; không cộng lại phiếu trước kỳ.
- Thưởng lễ theo từng nhân viên được tính vào chi phí Xưởng. Khoản đã nhận trực tiếp không cộng lại vào tiền công cuối tháng.
- Giờ qua đêm và làm tròn là cấu hình, không hard-code một công thức cho mọi cửa hàng.

## Chưa làm trong MVP

Nhiều tài khoản đám mây, đồng bộ Internet, công nợ chuyên sâu (sổ cái kế toán), máy chấm công, kết nối API ngân hàng / đối soát sao kê, hóa đơn điện tử, nhiều chi nhánh.

**Đã có trong MVP (nhẹ):** sổ khách mua theo shop, trả nợ một phần trên phiếu bán, in danh sách nợ + mã VietQR từ TK nhận khai báo local ở Cài đặt (không gọi API ngân hàng).

Phân phối không có lương. Lãi kỳ chỉ hiện sau khi chốt. Tồn đầu và cuối kỳ được định giá từ phiếu nhập mới nhất trở về trước.

## Bổ sung 19/11/2026

Tiền công, phụ cấp và khấu trừ giữ theo từng tháng theo xác nhận người dùng. Ứng lương mới cần ngày thực chi. Không dùng FIFO. Thiếu giá vốn phải hiển thị thiếu dữ liệu, không coi là 0.

## Ràng buộc audit bổ sung 19/11

Lãi chốt Phân phối không coi giá chuyển nội bộ là doanh thu và loại giá chuyển ra khỏi chi phí hàng của Phân phối. Giá tham khảo0/thiếu không tạo lãi giả. Sửa phiếu nhập kiểm tra tồn cuối trong transaction. Staging phải kiểm tra FK sau import và không thay DB thật. Không có migration bổ sung. Giới hạn nghiệm thu ghi tại audit-followup-20261119.md.

## Giữ tồn giữa tháng/năm

Tồn nguyên liệu cuối kỳ được giữ nguyên kg từng loại khi xem kỳ kế tiếp. Ví dụ 200kg loại1 và400kg loại2 thì đầu kỳ sau là đúng hai dòng tổng600kg, không nhập mới, không tự chia đều và không cộng trùng khi chốt cả tháng/năm. Chỉ nhận nguồn chốt kết thúc ngay trước ngày đầu kỳ; nếu tháng trước chưa chốt thì báo chưa có số chốt, giữ dữ liệu kho liên tục.

Chốt tháng không yêu cầu nhập tiền. Chỉ nhập kg nguyên liệu; vụn tùy chọn. Bỏ trống vụn tháng không chốt giá trị vụn năm hoặc ngăn kiểm kê năm. Số tiền chưa đủ căn cứ không được tự coi là0 để báo lãi.

## Audit tại b290e3c

Không đổi các định nghĩa nghiệp vụ. Ghi chứng từ và khóa tháng phải đồng bộ bằng transaction để không ghi sau bước khóa. Backup phải giữ thời điểm lịch sử, từ chối sản phẩm thiếu ảnh staging và FK không hợp lệ. Recovery end-to-end vẫn NOT_VERIFIED; restore trực tiếp database hoạt động tiếp tục khóa.

V43 chỉ sửa CHECK tiền công để khớp công thức Java đã trừ tiền ứng; không sửa công thức tính công hoặc số tiền lịch sử. Không áp dụng migration này vào database thật trong audit. Nếu dữ liệu cũ không thỏa ràng buộc mới, dừng nâng cấp và đối chiếu; không tự sửa số liệu. Bằng chứng/giới hạn xem audit-b290-20261119.md.

Audit tiếp theo b361221 giữ nguyên nghiệp vụ và công thức: ghi/chốt đồng bộ khóa shop và guard dùng bản đọc hiện hành của kỳ đã chốt, tránh transaction có snapshot cũ ghi vào năm vừa chốt. V43 chỉ kiểm thử nâng cấp trên bản sao và xuất báo cáo SELECT; không tự sửa dữ liệu lịch sử. Xem audit-next-main.md cho bằng chứng tại thời điểm audit đó.

## Hoàn thiện 20/11/2026

V44 thêm historical_username vào admin_users. Backup mới giữ ba tài khoản vận hành `admin`, `phanphoi`, `xuong` cùng hash mật khẩu, quyền và trạng thái trong archive mã hóa để phục hồi vẫn dùng mật khẩu cũ; không mang phiên. Các tác giả khác đang được nghiệp vụ/nhật ký tham chiếu được giữ dưới dạng danh tính lịch sử: ID và tên gốc được giữ, username đăng nhập riêng __historical_ID, is_active=false, password_hash cố định !HISTORICAL_ACTOR. CHECK không cho kích hoạt danh tính này. DB đang dùng không bị thay thế. Nhật ký thao tác được giữ. Backup cũ thiếu tài khoản vận hành sẽ tạo mật khẩu lần đầu khi khởi động DB phục hồi.

Đảo phiếu là sửa sai trong tháng gốc đang mở: ngày phiếu đảo và biến động dùng ngày nghiệp vụ gốc; confirmed_at/cancelled_at và nhật ký giữ thời điểm thao tác thực tế. Cặp nội bộ được khóa theo thứ tự cố định. Không dùng đảo phiếu để điều chỉnh một kỳ đã khóa.

Phục hồi tách biệt sinh `verified-recovery.json` sau khi kiểm tra số dòng, khóa ngoại, `PRAGMA integrity_check` và ảnh trên tệp SQLite riêng (`aluminum_restore_*.sqlite`). Desktop cho chọn **Dùng dữ liệu này**, tự chuyển sang tệp SQLite `aluminum_restore_*` trên loopback và thử quay lại tệp SQLite trước nếu lỗi; không ghi đè dữ liệu cũ. Khóa phục hồi đã dùng giải mã bản sao được lưu trong Windows Credential Manager để mở lại ứng dụng. Backend đã chuyển có runtime riêng, sao lưu local tự động và bản sao cấu hình R2 đã nhập; người dùng phải kiểm tra kết nối R2 và cất khóa phục hồi ngoài máy. Restore trực tiếp ghi đè cơ sở dữ liệu vẫn khóa. Xem `docs/recovery-runbook.md`.


## Nhập sổ giấy trong kỳ đang làm việc

Phiếu mua/bán ghi ngày đầy đủ, có nguồn và mã do app tạo. Thanh toán sửa ngày được với cùng khoản tiền và có nhật ký, không nhập lý do. Chỉ sửa trong kỳ năm chưa chốt, kể cả tháng trước đã khóa. Chi phí giấy có thể ghi tổng tháng. Công thợ giấy đã trả đủ có thể nhập tổng từng người, ghi ứng và phần trả cuối tháng mà chỉ ghi một khoản chi. Báo cáo tháng trừ chi hoạt động và tiền công, lãi tạm tính giữ riêng với lãi chốt năm.

Chốt sổ tháng là tùy chọn. Bỏ qua nếu chưa cân, không ghi số 0 thay chỗ trống. Chốt tháng Phân phối có số cân thật điều chỉnh tồn kho theo từng sản phẩm và loại nhôm, trừ cả chênh lệch và phân loại phần vụn thuộc số thiếu. Nếu đã điều chỉnh và số cân vẫn khớp thì không trừ lần nữa. Chốt năm dùng ngày kết thúc kỳ do người dùng chọn và kiểm kê tại mốc đó, không cần bản chốt tháng. Khóa tháng chỉ chặn lập/sửa/hủy/đảo chứng từ thường; kiểm kê tồn kho Phân phối (kể cả khi chốt sổ tháng hoặc chuẩn bị chốt năm) vẫn thực hiện được trong tháng đã khóa miễn kỳ năm chưa chốt và chưa có biến động kho sau ngày kiểm kê.

Chốt sổ tháng Xưởng hiển thị riêng tồn đầu tháng, nhập và giao theo loại. Phiếu ngoài tháng hoặc ngoài kỳ đã chọn không được tính vào nhập/giao của tháng.


Màn Chốt năm quản lý ngày kết thúc và xác nhận chốt kỳ. Tổng quan giữ Khóa tháng để sang tháng mới.


Cho phép xóa thiết lập kỳ tạo nhầm nếu chưa mở tháng, chưa có dữ liệu và chưa chốt. Hộp thoại xác nhận ghi rõ kỳ và ngày bắt đầu.


Xưởng và Phân phối phải xác nhận khi sửa mốc ngày đã lưu. Khi đổi ngày bắt đầu thành công, app tự chọn tháng đầu tương ứng. Ngày kết thúc không được bỏ lại tháng đã mở hoặc giao dịch đã ghi.


Bản desktop hỗ trợ bàn giao backend local do dev-backend.ps1 bật với cấu hình database mặc định. Tiến trình bên ngoài không bật bàn giao không bị dừng.


Phiếu chi tự lập ngoài công thợ được sửa trong tháng mở chưa chốt sổ. Giữ mã phiếu. Khoản thanh toán gắn phiếu nguồn và khoản công thợ tiếp tục chỉnh ở luồng gốc.

Xưởng được tạo ngày lễ tương lai trong kỳ đang làm việc trước khi mở tháng. Ghi nhận thưởng vẫn cần mở tháng và kỳ công.

Số liệu Phân phối theo tháng lấy giao của tháng và kỳ. Tồn kiểm kê tháng và giá trị tồn báo cáo đều theo ngày cuối khoảng xem. Báo cáo cả kỳ đang mở đến hiện tại, còn quyết toán có thể dùng mốc kiểm kê được ghi riêng.

Danh mục nhà cung cấp dùng riêng cho từng cửa hàng. Công nợ tính theo từng phiếu nhập ngoài đã xác nhận, lấy tiền hàng trừ khoản trả đã ghi. Cước đã trả hiển thị riêng và không cộng vào công nợ.

Bên Phân phối, một lần trả nợ có thể phân bổ vào nhiều phiếu còn nợ của cùng nhà cung cấp. Phân bổ ưu tiên phiếu cũ trong danh sách đã chọn, kiểm tra lại dư nợ trước khi ghi và hiện một lần trả trong lịch sử nhà cung cấp.

Sửa ngày thực trả trong lịch sử nhà cung cấp bên Phân phối áp dụng cho toàn bộ lần trả. Sổ thu chi dùng ngày đã sửa, số tiền và phân bổ giữ nguyên. Chỉ sửa nếu cả ngày cũ và ngày mới thuộc tháng đã mở và chưa có bản chốt sổ tháng hoặc chốt kỳ.

Sổ công nợ khách hỗ trợ chọn khoảng ngày giao qua nhiều tháng và đối chiếu các phiếu bán ngoài còn nợ. Các khoản đã trả của phiếu được chọn hiển thị theo ngày thực nhận.

Nhập cả tháng trên phiếu bán cho ghi ngày giao và giá theo kg riêng từng dòng. Sổ khách tính các phiếu từ ngày giao thực tế.

Định giá nhôm tồn ở Xưởng theo số cân thực tế và đơn giá đ/kg nhập tay khi chốt tháng hoặc chốt kỳ. Phế liệu có số cân và giá trị riêng.

Sổ cũ của khách Xưởng lưu ngày chốt trước kỳ và số tiền nợ. Nhập, sửa, xóa và đánh dấu chờ đối chiếu được lưu theo lịch sử. Tổng sau đối chiếu bằng số dư sổ cũ cộng tiền hàng trừ tiền đã thu phát sinh sau ngày chốt đến ngày xem. Khi chờ đối chiếu, tổng hiện Chưa xác định. Không tạo giao dịch tài chính.

Đối chiếu nợ sổ cũ được ghi theo ngày thao tác trên máy chủ kể cả khi tháng làm việc đã khóa. Kỳ quyết toán đã chốt vẫn được bảo vệ.

Khi chuyển khỏi tháng đang mở, Tổng quan cho phép khóa rồi chuyển, chuyển và giữ tháng mở, hoặc ở lại. Chốt kỳ yêu cầu khóa các tháng đã mở hoặc có phát sinh trong khoảng kỳ. Tháng chưa mở và trống được bỏ qua.

Khi khách Xưởng chốt một đợt giao hàng, phiếu thu có thể kèm tiền giảm. Ngày thực nhận cũng là ngày ghi giảm. Các lần thu chung trước đó trong khoảng giao được trừ theo ngày nhận, các lần thu gắn đợt được tính theo ngày kết thúc đợt, khoản thu riêng theo hóa đơn được trừ theo hóa đơn. Các đợt giảm có thể giống hệt hoặc tách biệt.
Bù trừ tiền mua lại nhôm giảm đồng thời phải thu khách và phải trả trên phiếu nhập. Giao dịch không tạo thực thu hoặc thực chi.

Nhôm xưởng mua lại từ khách được quản lý theo lô của từng dòng nhập. Khi xuất phối trộn, phân bổ giá vốn theo kg thực dùng của mỗi nguồn. Công nợ và số tiền bán vẫn theo chứng từ gốc.
