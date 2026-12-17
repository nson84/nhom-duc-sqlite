package com.aluminum.manager.finance;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.security.CurrentAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnnualBookService {
    private final JdbcTemplate jdbc;
    private final ShopAccess shops;
    private final YearEndBalanceService yearPeriods;

    private final CustomerService customerLedger;

    public AnnualBookService(JdbcTemplate jdbc, ShopAccess shops, YearEndBalanceService yearPeriods, CustomerService customerLedger) {
        this.jdbc = jdbc;
        this.shops = shops;
        this.yearPeriods = yearPeriods;
        this.customerLedger = customerLedger;
    }

    public record Customer(long id, String name, String phone, String note, BigDecimal openingDebt,
                           BigDecimal sales, BigDecimal receipts, BigDecimal closingDebt,
                           BigDecimal receivedNow, BigDecimal currentDebt, List<CustomerPayment> payments) {}
    public record CustomerPayment(LocalDate date, BigDecimal amount) {}
    public record Sale(long id, Long customerId, String customerName, String code, LocalDateTime date,
                       String seller, String receiver, BigDecimal total, BigDecimal paidAsOf,
                       BigDecimal paidNow, BigDecimal openingPaid, String notes, BigDecimal discountAsOf, BigDecimal discountNow) {}
    public record SaleItem(long documentId, String product, String category, BigDecimal quantity,
                           String unit, BigDecimal quantityKg, BigDecimal unitPrice, BigDecimal amount) {}
    public record Purchase(long id, String supplier, String code, LocalDateTime date, BigDecimal total,
                           BigDecimal paidAsOf, String notes, boolean internal, Long supplierId, String supplierName) {}
    public record Transfer(long id, String code, LocalDateTime date, BigDecimal total) {}
    public record Payment(long documentId, LocalDateTime date, BigDecimal amount, String method,
                          String collector, String note) {}
    public record DebtPayment(LocalDateTime date, BigDecimal amount, BigDecimal discountAmount) {}
    public record DebtInvoice(long id, String code, String type, String party, LocalDateTime date,
                              BigDecimal openingDebt, BigDecimal paidInPeriod, BigDecimal remainingDebt, BigDecimal currentDebt,
                              List<DebtPayment> payments) {}
    public record Carryover(LocalDate from, LocalDate to, List<DebtInvoice> invoices) {}

    @Transactional(readOnly = true)
    public Carryover carryover(int year) {
        var user = CurrentAdmin.get();
        if (user.role() == UserRole.ADMIN)
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ cửa hàng được xem công nợ chuyển kỳ", null);
        long shopId = shops.idOf(user.shopCode());
        var period = yearPeriods.period(year, user.shopCode());
        if (!period.started()) throw invalid("Hãy lưu ngày bắt đầu kỳ trước khi xem công nợ");
        var start = SqlDialect.bindDateTime(period.periodFrom().atStartOfDay());
        var end = SqlDialect.bindDateTime(period.periodTo().plusDays(1).atStartOfDay());
        var invoices = new LinkedHashMap<Long, DebtInvoice>();
        jdbc.query("""
                WITH old_docs AS (
                    SELECT d.id, d.document_code, d.document_type, d.document_date, d.total_amount,
                           COALESCE(c.name, d.counterparty_name) AS party
                    FROM stock_documents d LEFT JOIN customers c ON c.id = d.customer_id
                    WHERE d.shop_id = ? AND d.document_date < ? AND d.status = 'CONFIRMED'
                      AND d.document_type IN ('SALE', 'PURCHASE') AND d.is_internal = 0
                ), payments AS (
                    SELECT p.document_id, p.payment_date AS paid_at, p.amount, COALESCE(f.discount_vnd, 0) AS discount
                    FROM sales_payments p JOIN old_docs d ON d.id = p.document_id
                    LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE d.document_type = 'SALE'
                    UNION ALL
                    SELECT f.reference_id, f.transaction_date, decimal_add(f.amount, f.supplier_discount_amount), 0
                    FROM financial_transactions f JOIN old_docs d ON d.id = f.reference_id
                    WHERE d.document_type = 'PURCHASE' AND f.reference_type = 'STOCK_DOCUMENT'
                      AND f.category = 'PURCHASE_PAYMENT' AND f.status = 'CONFIRMED'
                ), balances AS (
                    SELECT document_id,
                           COALESCE(decimal_sum(CASE WHEN paid_at < ? THEN decimal_add(amount, discount) ELSE '0' END), '0') AS paid_before,
                           COALESCE(decimal_sum(CASE WHEN paid_at >= ? AND paid_at < ? THEN amount ELSE '0' END), '0') AS paid_in_period,
                           COALESCE(decimal_sum(CASE WHEN paid_at >= ? AND paid_at < ? THEN discount ELSE '0' END), '0') AS discount_in_period,
                           COALESCE(decimal_sum(decimal_add(amount, discount)), '0') AS paid_total
                    FROM payments GROUP BY document_id
                )
                SELECT d.*, decimal_subtract(d.total_amount, COALESCE(b.paid_before, '0')) AS opening_debt,
                       COALESCE(b.paid_in_period, '0') AS paid_in_period, COALESCE(b.discount_in_period, '0') AS discount_in_period,
                       decimal_max(decimal_subtract(d.total_amount, COALESCE(b.paid_total, '0')), '0') AS current_debt, p.paid_at, p.amount, p.discount
                FROM old_docs d LEFT JOIN balances b ON b.document_id = d.id
                LEFT JOIN payments p ON p.document_id = d.id
                WHERE decimal_compare(d.total_amount, COALESCE(b.paid_before, '0')) > 0
                ORDER BY d.document_date DESC, d.id DESC, p.paid_at
                """, rs -> {
            long id = rs.getLong("id");
            var invoice = invoices.get(id);
            if (invoice == null) {
                var opening = rs.getBigDecimal("opening_debt");
                var paid = rs.getBigDecimal("paid_in_period");
                invoice = new DebtInvoice(id, rs.getString("document_code"), rs.getString("document_type"),
                        rs.getString("party"), SqlDialect.readDateTime(rs, "document_date"),
                        opening, paid, opening.subtract(paid).subtract(rs.getBigDecimal("discount_in_period")).max(BigDecimal.ZERO),
                        rs.getBigDecimal("current_debt"), new ArrayList<>());
                invoices.put(id, invoice);
            }
            var paidAt = SqlDialect.readDateTime(rs, "paid_at");
            if (paidAt != null) invoice.payments().add(new DebtPayment(paidAt, rs.getBigDecimal("amount"), rs.getBigDecimal("discount")));
        }, shopId, start, start, start, end, start, end);
        return new Carryover(period.periodFrom(), period.periodTo(), List.copyOf(invoices.values()));
    }
    public record Transaction(String code, LocalDateTime date, String category, BigDecimal amount,
                              String counterparty, String spentBy, String description, String reference,
                              boolean monthlySummary, String receiptPayer, String receiptReceiver) {}
    public record Stock(String product, String category, BigDecimal quantityKg, BigDecimal value) {}
    public record Wage(int year, int month, long employeeId, String employee, BigDecimal days, BigDecimal basePay,
                       BigDecimal overtimePay, BigDecimal bonusPay, BigDecimal allowances,
                       BigDecimal deductions, BigDecimal advanceAmount, BigDecimal totalPay) {}
    public record WageEvent(int year, int month, long employeeId, String employee, LocalDate date, String kind,
                            BigDecimal amount, String note, boolean received) {}
    public record Book(int year, String periodName, LocalDate periodFrom, LocalDate periodTo, String shopCode, String shopName, List<Customer> customers,
                       List<Sale> sales, List<SaleItem> saleItems, List<Payment> payments,
                       List<Purchase> purchases, List<SaleItem> purchaseItems,
                       List<Transfer> transfersOut, List<SaleItem> transferItems,
                       List<Transaction> receipts, List<Transaction> expenses, List<Stock> stock, List<Wage> wages,
                       List<WageEvent> wageEvents,
                       BigDecimal inventoryValue, BigDecimal profit, boolean closed) {}

    @Transactional(readOnly = true)
    public Book book(int year, String code) {
        if (year < 2000 || year > 2100) throw invalid("Năm không hợp lệ");
        if (!ShopContext.DISTRIBUTION.equals(code) && !ShopContext.MANUFACTURING.equals(code))
            throw invalid("Cửa hàng không hợp lệ");
        var user = CurrentAdmin.get();
        if (user.role() == UserRole.ADMIN || !code.equals(user.shopCode()))
            throw new BusinessException(ErrorCode.FORBIDDEN, "Không được xem sổ của cửa hàng khác", null);
        long shopId = shops.idOf(code);
        var selectedPeriod = yearPeriods.period(year, code);
        if (!selectedPeriod.started()) throw invalid("Hãy lưu ngày bắt đầu kỳ trước khi xem Sổ cuối năm");
        LocalDate[] period = {selectedPeriod.periodFrom(), selectedPeriod.periodTo()};
        String start = SqlDialect.bindDateTime(period[0].atStartOfDay());
        String end = SqlDialect.bindDateTime(period[1].plusDays(1).atStartOfDay());

        boolean workshop = ShopContext.MANUFACTURING.equals(code);
        List<Customer> customers = workshop ? workshopCustomers(shopId, period[0], period[1]) : jdbc.query("""
                SELECT c.id, c.name, c.phone, c.note,
                  decimal_subtract(COALESCE((SELECT decimal_sum(d.total_amount) FROM stock_documents d
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ?), '0'),
                  COALESCE((SELECT decimal_sum(decimal_add(p.amount, COALESCE(f.discount_vnd, 0))) FROM sales_payments p JOIN stock_documents d ON d.id = p.document_id
                    LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ? AND p.payment_date < ?), '0')) AS opening_debt,
                  COALESCE((SELECT decimal_sum(d.total_amount) FROM stock_documents d
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date >= ? AND d.document_date < ?), '0') AS sales,
                  COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p JOIN stock_documents d ON d.id = p.document_id
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ? AND p.payment_date >= ? AND p.payment_date < ?), '0') AS receipts,
                  COALESCE((SELECT decimal_sum(f.discount_vnd) FROM sales_payments p JOIN stock_documents d ON d.id = p.document_id
                    JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ? AND p.payment_date >= ? AND p.payment_date < ?), '0') AS discounts
                FROM customers c WHERE c.shop_id = ? AND EXISTS (
                    SELECT 1 FROM stock_documents d
                    WHERE d.customer_id = c.id AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ?
                ) ORDER BY c.name
                """, (rs, i) -> {
            BigDecimal opening = rs.getBigDecimal("opening_debt");
            BigDecimal sales = rs.getBigDecimal("sales");
            BigDecimal receipts = rs.getBigDecimal("receipts");
            return new Customer(rs.getLong("id"), rs.getString("name"), rs.getString("phone"), rs.getString("note"),
                    opening, sales, receipts, opening.add(sales).subtract(receipts).subtract(rs.getBigDecimal("discounts")), null, null, List.of());
        }, start, start, start, start, end, end, start, end, end, start, end, shopId, end);

        List<Sale> sales = jdbc.query("""
                SELECT d.id, d.customer_id, COALESCE(c.name, d.counterparty_name, '') AS customer_name,
                  d.document_code, d.document_date, d.issued_by, d.received_by, d.total_amount, d.notes,
                  COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p
                    WHERE p.document_id = d.id AND p.payment_date < ?), '0') AS paid_as_of,
                  COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p
                    WHERE p.document_id = d.id), '0') AS paid_now,
                  COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p
                    WHERE p.document_id = d.id AND p.payment_date < ?), '0') AS opening_paid,
                  COALESCE((SELECT decimal_sum(f.discount_vnd) FROM sales_payments p
                    JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE p.document_id = d.id AND p.payment_date < ?), '0') AS discount_as_of,
                  COALESCE((SELECT decimal_sum(f.discount_vnd) FROM sales_payments p
                    JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE p.document_id = d.id), '0') AS discount_now
                FROM stock_documents d LEFT JOIN customers c ON c.id = d.customer_id
                WHERE d.shop_id = ? AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                  AND d.is_internal = 0 AND d.document_date < ?
                  AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
                  AND (d.document_date >= ? OR decimal_compare(d.total_amount, COALESCE((SELECT decimal_sum(decimal_add(p.amount, COALESCE(f.discount_vnd, 0)))
                    FROM sales_payments p LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
                    WHERE p.document_id = d.id AND p.payment_date < ?), '0')) > 0
                    OR EXISTS (SELECT 1 FROM sales_payments p WHERE p.document_id = d.id
                      AND p.payment_date >= ? AND p.payment_date < ?))
                ORDER BY COALESCE(c.name, d.counterparty_name), d.document_date, d.id
                """, (rs, i) -> new Sale(rs.getLong("id"), SqlDialect.readNullableLong(rs, "customer_id"),
                rs.getString("customer_name"), rs.getString("document_code"),
                SqlDialect.readDateTime(rs, "document_date"), rs.getString("issued_by"),
                rs.getString("received_by"), rs.getBigDecimal("total_amount"), rs.getBigDecimal("paid_as_of"),
                rs.getBigDecimal("paid_now"), rs.getBigDecimal("opening_paid"), rs.getString("notes"),
                rs.getBigDecimal("discount_as_of"), rs.getBigDecimal("discount_now")), end, start, end, shopId, end, start, end, start, end);

        List<SaleItem> items = jdbc.query("""
                SELECT i.document_id, i.product_name_snapshot, COALESCE(i.category_name_snapshot, ''), i.quantity_document,
                  i.unit_name_snapshot, i.quantity_base, i.unit_price, i.line_total
                FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
                WHERE d.shop_id = ? AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                  AND d.is_internal = 0 AND d.document_date < ? ORDER BY i.document_id, i.id
                """, (rs, i) -> new SaleItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBigDecimal(4), rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), shopId, end);

        List<Payment> payments = jdbc.query("""
                SELECT p.document_id, p.payment_date, p.amount, p.payment_method, p.collected_by_name, p.note
                FROM sales_payments p JOIN stock_documents d ON d.id = p.document_id
                WHERE d.shop_id = ? AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                  AND d.is_internal = 0 AND d.document_date < ?
                ORDER BY p.document_id, p.payment_date, p.id
                """, (rs, i) -> new Payment(rs.getLong(1), SqlDialect.readDateTime(rs, 2),
                rs.getBigDecimal(3), rs.getString(4), rs.getString(5), rs.getString(6)), shopId, end);

        List<Purchase> purchases = jdbc.query("""
                WITH settlements(purchase_id, settled_at, amount) AS (
                  SELECT f.reference_id, f.transaction_date, decimal_add(f.amount, f.supplier_discount_amount)
                  FROM financial_transactions f
                  WHERE f.shop_id = ? AND f.reference_type = 'STOCK_DOCUMENT'
                    AND f.category = 'PURCHASE_PAYMENT' AND f.status = 'CONFIRMED' AND f.transaction_date < ?
                  UNION ALL
                  SELECT o.purchase_id, o.effective_date, o.amount FROM customer_supplier_offsets o
                  JOIN stock_documents p ON p.id = o.purchase_id
                  WHERE ? AND p.shop_id = ? AND o.void_reason IS NULL AND o.effective_date < date(?)
                ), balances AS (
                  SELECT purchase_id, decimal_sum(amount) AS paid_as_of, MAX(settled_at) AS latest_settlement
                  FROM settlements GROUP BY purchase_id
                )
                SELECT d.id, d.counterparty_name, d.document_code, d.document_date, d.total_amount, d.notes, d.is_internal,
                  COALESCE(b.paid_as_of, '0'), d.supplier_id, s.name
                FROM stock_documents d
                LEFT JOIN balances b ON b.purchase_id = d.id
                LEFT JOIN suppliers s ON s.id = d.supplier_id AND s.shop_id = d.shop_id
                WHERE d.shop_id = ? AND d.document_type = 'PURCHASE' AND d.status = 'CONFIRMED'
                  AND d.document_date < ?
                  AND (d.is_internal = 1 OR d.document_date >= ?
                    OR decimal_compare(d.total_amount, COALESCE(b.paid_as_of, '0')) > 0
                    OR date(b.latest_settlement) >= date(?))
                ORDER BY d.counterparty_name, d.document_date, d.id
                """, (rs, i) -> new Purchase(rs.getLong(1), rs.getString(2), rs.getString(3),
                SqlDialect.readDateTime(rs, 4), rs.getBigDecimal(5), rs.getBigDecimal(8),
                rs.getString(6), rs.getBoolean(7), SqlDialect.readNullableLong(rs, "supplier_id"), rs.getString(10)),
                shopId, end, workshop, shopId, end, shopId, end, start, start);

        List<SaleItem> purchaseItems = jdbc.query("""
                SELECT i.document_id, i.product_name_snapshot, COALESCE(i.category_name_snapshot, ''),
                  i.quantity_document, i.unit_name_snapshot, i.quantity_base, i.unit_price, i.line_total
                FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
                WHERE d.shop_id = ? AND d.document_type = 'PURCHASE' AND d.status = 'CONFIRMED'
                  AND d.document_date < ? ORDER BY i.document_id, i.id
                """, (rs, i) -> new SaleItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBigDecimal(4), rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), shopId, end);

        List<Transfer> transfersOut = ShopContext.DISTRIBUTION.equals(code) ? jdbc.query("""
                SELECT id, document_code, document_date, total_amount
                FROM stock_documents
                WHERE shop_id = ? AND document_type = 'SALE' AND status = 'CONFIRMED'
                  AND is_internal = 1 AND document_date >= ? AND document_date < ?
                ORDER BY document_date, id
                """, (rs, i) -> new Transfer(rs.getLong(1), rs.getString(2),
                SqlDialect.readDateTime(rs, 3), rs.getBigDecimal(4)), shopId, start, end) : List.of();
        List<SaleItem> transferItems = transfersOut.isEmpty() ? List.of() : jdbc.query("""
                SELECT i.document_id, i.product_name_snapshot, COALESCE(i.category_name_snapshot, ''),
                  i.quantity_document, i.unit_name_snapshot, i.quantity_base, i.unit_price, i.line_total
                FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
                WHERE d.shop_id = ? AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
                  AND d.is_internal = 1 AND d.document_date >= ? AND d.document_date < ?
                ORDER BY i.document_id, i.id
                """, (rs, i) -> new SaleItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBigDecimal(4), rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), shopId, start, end);

        List<Transaction> receipts = transactions(shopId, start, end, "INCOME");
        List<Transaction> expenses = transactions(shopId, start, end, "EXPENSE");
        List<Stock> stock = ShopContext.DISTRIBUTION.equals(code) ? distributionStock(shopId, end) : factoryStock(year);
        List<Wage> wages = ShopContext.MANUFACTURING.equals(code) ? wages(shopId, period[0], period[1]) : List.of();
        List<WageEvent> wageEvents = ShopContext.MANUFACTURING.equals(code) ? wageEvents(shopId, period[0], period[1]) : List.of();
        var closing = jdbc.query("""
                SELECT inventory_value, profit FROM year_end_balances WHERE shop_id = ? AND year_number = ?
                """, (rs, i) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)}, shopId, year)
                .stream().findFirst().orElse(null);
        return new Book(year, selectedPeriod.periodName(), period[0], period[1], code, shops.shopName(code), customers, sales, items, payments, purchases, purchaseItems, transfersOut, transferItems,
                receipts, expenses, stock, wages, wageEvents, closing == null ? null : closing[0],
                closing == null ? null : closing[1], closing != null);
    }

    private List<Customer> workshopCustomers(long shopId, LocalDate from, LocalDate to) {
        String end = SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay());
        LocalDate today = LocalDate.now();
        return jdbc.query("""
                SELECT c.id, c.name, c.phone, c.note FROM customers c
                WHERE c.shop_id=? AND (
                    EXISTS (SELECT 1 FROM stock_documents d WHERE d.customer_id=c.id AND d.shop_id=c.shop_id
                        AND d.document_type='SALE' AND d.status='CONFIRMED' AND d.is_internal=0
                        AND d.document_date<? AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
                        AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id))
                    OR EXISTS (SELECT 1 FROM financial_transactions f WHERE f.reference_type='CUSTOMER_RECEIPT'
                        AND f.reference_id=c.id AND f.shop_id=c.shop_id AND f.status='CONFIRMED' AND f.transaction_date<?)
                    OR EXISTS (SELECT 1 FROM customer_service_charges s WHERE s.customer_id=c.id AND s.service_date<=?)
                    OR EXISTS (SELECT 1 FROM customer_paper_ledger p WHERE p.customer_id=c.id
                        AND p.action IN ('OPEN','EDIT') AND p.effective_date<=?)
                ) ORDER BY c.name
                """, (rs, index) -> {
            long id = rs.getLong("id");
            var totals = customerLedger.workshopBookTotals(id, from, to, today);
            var payments = customerLedger.receipts(id).stream()
                    .filter(receipt -> "CONFIRMED".equals(receipt.status()) && receipt.amount().signum() > 0)
                    .map(receipt -> new CustomerPayment(LocalDate.parse(receipt.date().substring(0, 10)), receipt.amount()))
                    .filter(payment -> !payment.date().isBefore(from) && !payment.date().isAfter(today))
                    .sorted(java.util.Comparator.comparing(CustomerPayment::date))
                    .toList();
            return new Customer(id, rs.getString("name"), rs.getString("phone"), rs.getString("note"),
                    totals.openingDebt(), totals.sales(), totals.receipts(), totals.closingDebt(),
                    totals.receivedNow(), totals.currentDebt(), payments);
        }, shopId, end, end, SqlDialect.bindDate(to), SqlDialect.bindDate(to));
    }

    private List<Transaction> transactions(long shopId, String start, String end, String type) {
        return jdbc.query("""
                SELECT f.transaction_code, f.transaction_date, f.category, f.amount,
                  COALESCE(c.name, d.counterparty_name, s.buyer_name, '') AS counterparty,
                  f.spent_by, f.description,
                  COALESCE(d.document_code, CASE WHEN s.id IS NOT NULL THEN 'Phế liệu #' || s.id ELSE '' END) AS reference,
                  f.monthly_summary, f.receipt_payer, f.receipt_receiver
                FROM financial_transactions f
                LEFT JOIN stock_documents d ON f.reference_type = 'STOCK_DOCUMENT' AND f.reference_id = d.id
                LEFT JOIN customers c ON c.id = d.customer_id
                LEFT JOIN factory_scrap_sales s ON f.reference_type = 'SCRAP_SALE' AND f.reference_id = s.id
                WHERE f.shop_id = ? AND f.transaction_type = ? AND f.status = 'CONFIRMED'
                  AND f.is_internal = 0 AND f.transaction_date >= ? AND f.transaction_date < ?
                ORDER BY f.transaction_date, f.id
                """, (rs, i) -> new Transaction(rs.getString(1), SqlDialect.readDateTime(rs, 2),
                rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8), rs.getBoolean(9),
                rs.getString("receipt_payer"), rs.getString("receipt_receiver")), shopId, type, start, end);
    }

    private List<Stock> distributionStock(long shopId, String end) {
        return jdbc.query("""
                SELECT p.name, c.name, decimal_sum(m.quantity_delta_base) AS quantity
                FROM stock_movements m JOIN products p ON p.id = m.product_id
                JOIN product_categories c ON c.id = m.category_id
                WHERE p.shop_id = ? AND m.movement_at < ?
                GROUP BY p.id, c.id HAVING decimal_compare(decimal_sum(m.quantity_delta_base), '0') <> 0
                ORDER BY p.name, c.name
                """, (rs, i) -> new Stock(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), null), shopId, end);
    }

    private List<Stock> factoryStock(int year) {
        return jdbc.query("""
                SELECT 'Nguyên liệu', c.name, r.quantity_kg, r.value_amount
                FROM factory_raw_counts r JOIN product_categories c ON c.id = r.category_id
                WHERE r.year_number = ?
                UNION ALL SELECT 'Phế liệu chưa bán', '', scrap_kg, scrap_value
                  FROM factory_year_counts WHERE year_number = ? AND decimal_compare(scrap_kg, '0') > 0
                UNION ALL SELECT 'Hàng đang làm', '', work_in_progress_kg, work_in_progress_value
                  FROM factory_year_counts WHERE year_number = ? AND decimal_compare(work_in_progress_kg, '0') > 0
                UNION ALL SELECT 'Thành phẩm chưa bán', '', finished_kg, finished_value
                  FROM factory_year_counts WHERE year_number = ? AND decimal_compare(finished_kg, '0') > 0
                ORDER BY 1, 2
                """, (rs, i) -> new Stock(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4)),
                year, year, year, year);
    }

    private List<Wage> wages(long shopId, LocalDate from, LocalDate to) {
        String monthEnd = SqlDialect.monthEndExpr("pp.period_year", "pp.period_month");
        return jdbc.query("""
                SELECT pp.period_year, pp.period_month, e.id, e.full_name, pd.credited_days, pd.base_pay, pd.overtime_pay,
                  pd.bonus_pay, pd.allowances, pd.deductions, pd.advance_amount, pd.total_pay
                FROM payroll_details pd JOIN payroll_periods pp ON pp.id = pd.payroll_period_id
                JOIN employees e ON e.id = pd.employee_id
                WHERE e.shop_id = ?
                  AND
                """ + " " + monthEnd + " >= ? AND " + monthEnd + " <= ?\nORDER BY pp.period_year, pp.period_month, e.full_name", (rs, i) -> new Wage(rs.getInt(1), rs.getInt(2), rs.getLong(3), rs.getString(4), rs.getBigDecimal(5),
                rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getBigDecimal(12)),
                shopId, SqlDialect.bindDate(from), SqlDialect.bindDate(to));
    }

    private List<WageEvent> wageEvents(long shopId, LocalDate from, LocalDate to) {
        String first = SqlDialect.bindDate(from.withDayOfMonth(1));
        String last = SqlDialect.bindDate(to.withDayOfMonth(to.lengthOfMonth()));
        List<WageEvent> events = new ArrayList<>(jdbc.query("""
                SELECT e.id, e.full_name, a.work_date, a.bonus_amount, a.bonus_notes
                FROM attendance_records a JOIN employees e ON e.id = a.employee_id
                WHERE e.shop_id = ? AND decimal_compare(a.bonus_amount, '0') > 0 AND a.work_date BETWEEN ? AND ?
                """, (rs, i) -> {
            LocalDate date = SqlDialect.readDate(rs, 3);
            return new WageEvent(date.getYear(), date.getMonthValue(), rs.getLong(1), rs.getString(2), date,
                    "Thưởng công", rs.getBigDecimal(4), rs.getString(5), false);
        }, shopId, first, last));
        events.addAll(jdbc.query("""
                SELECT e.id, e.full_name, h.holiday_date, h.name, h.bonus_amount, h.notes, b.received
                FROM holiday_employee_bonuses b JOIN holidays h ON h.id = b.holiday_id
                JOIN employees e ON e.id = b.employee_id
                WHERE e.shop_id = ? AND decimal_compare(h.bonus_amount, '0') > 0 AND h.holiday_date BETWEEN ? AND ?
                """, (rs, i) -> {
            LocalDate date = SqlDialect.readDate(rs, 3);
            return new WageEvent(date.getYear(), date.getMonthValue(), rs.getLong(1), rs.getString(2), date,
                    "Thưởng lễ: " + rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getBoolean(7));
        }, shopId, first, last));
        events.addAll(jdbc.query("""
                SELECT e.id, e.full_name, a.advance_date, a.amount, a.note
                FROM payroll_advance_entries a JOIN payroll_details pd ON pd.id = a.payroll_detail_id
                JOIN employees e ON e.id = pd.employee_id
                WHERE e.shop_id = ? AND a.advance_date BETWEEN ? AND ?
                """, (rs, i) -> {
            LocalDate date = SqlDialect.readDate(rs, 3);
            return new WageEvent(date.getYear(), date.getMonthValue(), rs.getLong(1), rs.getString(2), date,
                    "Ứng lương", rs.getBigDecimal(4), rs.getString(5), true);
        }, shopId, first, last));
        events.sort(Comparator.comparing(WageEvent::date).thenComparing(WageEvent::employee));
        return events;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message, null);
    }
}
