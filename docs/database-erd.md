# Sơ đồ dữ liệu

Khóa chính của `shop_month_periods` và `monthly_books` gồm `shop_id`, `month_start`, `period_year` từ SQLite V50. Migration giữ lại mã kỳ và dữ liệu của từng dòng cũ.

Schema SQLite duy nhất được quản lý bằng Flyway trong `backend/src/main/resources/db/sqlite` (từ `V48__baseline.sql` gộp toàn bộ lịch sử nghiệp vụ V1..V48, `V49` thêm chỉ mục duy nhất theo sổ và tên khách dùng collation `customer_name`, `V50` phạm vi tháng theo kỳ làm việc và `V51` thêm `stock_document_items.pricing_basis` để lưu đơn vị giá hoặc giá trọn sản phẩm). Sơ đồ dưới đây là quan hệ nghiệp vụ chính. Chi tiết khóa và ràng buộc nằm trong migration SQLite.

```mermaid
erDiagram
    shops ||--o{ products : quan_ly
    shops ||--o{ product_categories : phan_loai
    product_categories ||--o{ category_purchase_prices : gia_tham_khao
    products ||--o{ product_units : don_vi
    stock_documents ||--o{ stock_document_items : gom
    product_categories ||--o{ stock_document_items : loai_nhom
    stock_documents ||--o{ stock_movements : bien_dong
    stock_documents ||--o{ sales_payments : thu_tien
    customers ||--o{ stock_documents : mua
    employees ||--o{ attendance_records : diem_danh
    employees ||--o{ employee_pay_rates : muc_cong
    attendance_records ||--o{ overtime_records : tang_ca
    payroll_periods ||--o{ payroll_details : tinh_luong
    employees ||--o{ payroll_details : nhan_luong
    factory_scrap_sales ||--o{ factory_scrap_payments : thu_tien
    product_categories ||--o{ factory_raw_counts : kiem_ke
    factory_raw_counts ||--o{ factory_raw_count_layers : phan_bo
    stock_document_items ||--o{ factory_raw_count_layers : phieu_nhap
```

`stock_balances` theo cặp sản phẩm và loại nhôm; phân phối dùng biến động tồn, còn phiếu bán xưởng mới không tạo biến động tồn. `category_purchase_prices` lưu giá nhập tham khảo theo loại, không thay thế giá thực tế của phiếu nhập.

V23 bỏ khóa duy nhất `(category_id, effective_from)` của `category_purchase_prices` để giữ các lần đổi giá khác nhau trong cùng ngày; truy vấn giá theo ngày chọn mốc có ID mới nhất.

V48 thêm ba cột giá bán kg, tạ và tấn có thể để trống cho các mốc lịch sử. Dòng tạo từ form loại nhôm lưu cả ba mức theo lần thay đổi; dữ liệu lịch sử cũ giữ nguyên.

V20 tạo phiếu và thanh toán phế liệu, kiểm kê tổng theo năm. V21 thêm mã chống ghi trùng phế liệu. V22 thêm giá nhập tham chiếu cho dòng bán xưởng và bảng `factory_raw_counts`, `factory_raw_count_layers` lưu số kg theo loại cùng phân bổ vào các dòng nhập. Nếu lịch sử phiếu nhập không đủ kg, chức năng hiện báo lỗi; chưa có bảng nhập lớp tồn đầu kỳ theo loại riêng.

V24 lưu mức thưởng trên ngày lễ, trạng thái nhận theo từng nhân viên và khoản thưởng lễ đã cộng trong bảng lương.

V25 bổ sung phiếu chi cho các khoản thưởng lễ đã nhận. Phiếu chi gắn với ngày lễ và có khóa theo cặp ngày lễ, nhân viên.

V26 lưu mã phiên đăng nhập đã thu hồi. V27 thêm số tiền lương đã ứng, số giờ tăng ca đã duyệt và thưởng lễ đã nhận vào chi tiết kỳ tiền công.
V31 thêm `year_end_balances` (khóa `shop_id, year_number`) lưu bản chụp kg/giá trị tồn, nợ khách, nợ nhà cung cấp, lãi và thời điểm chốt. Phiếu và thanh toán gốc không bị chuyển hoặc nhân bản; các số dư vẫn được theo dõi liên tục qua năm.

V32 thêm `period_from`, `period_to` vào `year_end_balances` và `factory_year_counts`. Các bản cũ được gán 01/01–31/12 của `year_number` khi nâng cấp; dữ liệu phiếu và thanh toán không đổi. Các bản mới dùng ngày chốt do cửa hàng chọn.

V38–V39 thêm `shop_month_periods` với khóa `(shop_id, month_start)`, `period_year`, `opened_at`, `closed_at` nullable. Một dòng chưa có `closed_at` là tháng đang mở; có `closed_at` là tháng đã khóa. Migration chỉ thêm cấu trúc và đổi tên bảng mới, giữ nguyên phiếu, thanh toán và dữ liệu kho.

## Bổ sung 19/11/2026

V41 thêm payroll_advance_entries: payroll_detail_id, advance_date, amount, note, idempotency_key duy nhất. Không chuyển đổi số ứng tổng cũ thành ngày giả.

## V42 — chi tiết tồn cuối năm theo loại

year_end_inventory_categories: khóa (shop_id, year_number, category_id), category_name snapshot, raw_kg>=0; FK về year_end_balances và product_categories. Dòng lưu trong cùng giao dịch chốt năm, không cập nhật khi đọc đầu kỳ sau. Không chuyển/xóa dòng năm cũ hay tạo phiếu nhập chuyển tồn.

## V43 — ràng buộc thực lĩnh gồm tiền ứng

Chỉ thay CHECK chk_payroll_total để khớp công thức AttendanceService đã có: max(0, base_pay + overtime_pay + bonus_pay + allowances - deductions - advance_amount). Không UPDATE dữ liệu. Một ALTER nguyên tử; nếu bản ghi lịch sử không khớp thì nâng cấp thất bại và giữ ràng buộc cũ. Phải kiểm tra trên bản sao trước nâng cấp thật; audit chỉ áp dụng trên server test13307.

## V44 — tác giả lịch sử

admin_users thêm historical_username VARCHAR(80) NULL. CHECK chk_historical_actor_inactive yêu cầu bản ghi có historical_username luôn inactive và password_hash=!HISTORICAL_ACTOR. Tài khoản hiện hữu có historical_username=NULL giữ nguyên; không UPDATE dữ liệu cũ. Backup mới xuất ba tài khoản vận hành cùng hash/role/shop/trạng thái trong archive mã hóa; tác giả khác chỉ giữ ID/tên và FK, không mang hash/quyền/phiên. Username __historical_ID không chiếm tên admin/phanphoi/xuong. audit_logs được sao lưu.


V45 thêm stock_documents.paper_source và financial_transactions.monthly_summary mặc định false, cùng stock_document_items.entered_cost_per_kg nullable. Không cập nhật số tiền của dòng cũ.

V46 thêm đơn giá tăng ca buổi vào `employee_pay_rates` (mặc định 0) và đơn vị tính vào `overtime_records` (mặc định HOUR cho bản ghi cũ). Bản ghi SESSION lưu 0 giờ, đơn giá buổi trong `hourly_rate_snapshot`, thành tiền trong `amount`; không sửa số tiền tăng ca lịch sử.
V47 cho phép `backup_logs.status=PRUNED` để giữ nhật ký sau khi ứng dụng dọn tệp backup cũ trên máy.

V54 thêm stock_documents.freight_amount mặc định 0 và chỉ mục bảo đảm mỗi phiếu nhập có tối đa một khoản chi cước liên kết.

V55 thêm suppliers theo shop với khóa duy nhất trên tên chuẩn hóa và stock_documents.supplier_id để liên kết phiếu nhập. Phần tên đã ghi trên chứng từ được giữ để đối chiếu.

V56 thêm financial_transactions.paper_source mặc định 0. Phiếu tổng tháng cũ vẫn được nhận diện bằng monthly_summary.

SQLite V57 thêm `factory_raw_counts.unit_price_per_kg` cho giá tồn nhập tay của Xưởng. Đơn giá chốt tháng được lưu trong JSON bản chốt.

V59 thêm customer_paper_ledger lưu sự kiện theo khách, ngày hiệu lực và phiếu thu nguồn. Mỗi khách có tối đa một số dư sổ giấy ban đầu.

V60 giữ lại sự kiện cũ, thêm phiên bản EDIT và DELETE. Số dư có hiệu lực là phiên bản cuối tại ngày xem.

V61 bổ sung discount_vnd (mặc định 0), settlement_from và settlement_to trên financial_transactions. Trạng thái phiếu quyết định hiệu lực cả tiền thu và tiền giảm.
V64 bổ sung stock_document_items.line_note dạng TEXT nullable để lưu ghi chú của từng dòng.
V65 bổ sung customer_service_charges có khóa yêu cầu duy nhất và liên kết khách hàng.

V66 bổ sung quan hệ từ dòng bán đến dòng nhập mua lại trên stock_document_items. View buyback_lots tính số còn từ các lần xuất đã xác nhận còn hiệu lực. Lô cũ lấy từ các phiếu bù trừ cần đối chiếu tồn trước khi dùng.

V67 thêm `financial_transactions.supplier_discount_amount` cho khoản giảm nợ bên Phân phối. `amount` tiếp tục lưu tiền thực chi. Công nợ cộng cả hai giá trị khi tính số đã tất toán của phiếu nhập.
