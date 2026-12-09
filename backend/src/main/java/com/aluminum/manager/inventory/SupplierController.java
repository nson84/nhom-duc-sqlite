package com.aluminum.manager.inventory;

import com.aluminum.manager.common.ApiResponse;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.NameValidation;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.security.CurrentAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.system.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/suppliers")
public class SupplierController {
    private static final String PURCHASES = """
            SELECT d.supplier_id, d.id, d.document_code, d.document_date, d.counterparty_name, d.total_amount, d.freight_amount,
                   COALESCE((SELECT decimal_sum(item.quantity_base) FROM stock_document_items item
                     WHERE item.document_id = d.id), '0') AS quantity_kg,
                   COALESCE((SELECT decimal_sum(amount) FROM (
                     SELECT decimal_add(f.amount, f.supplier_discount_amount) AS amount FROM financial_transactions f
                     WHERE f.shop_id=d.shop_id AND f.reference_type='STOCK_DOCUMENT'
                       AND f.reference_id=d.id AND f.category='PURCHASE_PAYMENT' AND f.status='CONFIRMED'
                     UNION ALL
                     SELECT o.amount FROM customer_supplier_offsets o WHERE o.purchase_id=d.id AND o.void_reason IS NULL
                   )), '0') AS paid
            FROM stock_documents d
            WHERE d.shop_id = ? AND d.document_type = 'PURCHASE' AND d.is_internal = 0
              AND d.reversal_of_document_id IS NULL AND d.trashed_at IS NULL AND d.status = 'CONFIRMED'
            """;

    private final JdbcTemplate jdbc;
    private final ShopAccess shops;
    private final AuditService audit;
    private final StockDocumentService stock;

    public SupplierController(JdbcTemplate jdbc, ShopAccess shops, AuditService audit, StockDocumentService stock) {
        this.jdbc = jdbc;
        this.shops = shops;
        this.audit = audit;
        this.stock = stock;
    }

    public record Supplier(long id, String name, String phone, String note) {}
    public record Summary(long id, String name, String phone, BigDecimal total, BigDecimal paid, BigDecimal debt) {}
    public record Purchase(long id, String documentCode, LocalDateTime documentDate, String supplierOnDocument,
                           BigDecimal total, BigDecimal paid, BigDecimal debt, BigDecimal freight, BigDecimal quantityKg) {}
    public record Detail(Supplier supplier, List<Purchase> purchases, List<StockDocumentService.SupplierPayment> payments) {}
    public record PaymentTarget(@jakarta.validation.constraints.Positive long documentId,
                                @jakarta.validation.constraints.Positive @jakarta.validation.constraints.NotNull BigDecimal debt) {}
    public record SupplierPaymentRequest(
            @jakarta.validation.constraints.NotNull UUID paymentId,
            @jakarta.validation.constraints.NotNull LocalDate paymentDate,
            @jakarta.validation.constraints.Positive @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.Digits(integer = 15, fraction = 4) BigDecimal amount,
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "TRANSFER|CASH") String paymentMethod,
            @NotBlank @Size(max = 80) String paidBy,
            @NotBlank @Size(max = 200) String receivedBy,
            @Size(max = 500) String note,
            @jakarta.validation.constraints.NotEmpty @Size(max = 500)
            List<@Valid @jakarta.validation.constraints.NotNull PaymentTarget> targets,
            @jakarta.validation.constraints.PositiveOrZero @jakarta.validation.constraints.Digits(integer = 15, fraction = 0)
            BigDecimal discountAmount) {
        public SupplierPaymentRequest(UUID paymentId, LocalDate paymentDate, BigDecimal amount, String paymentMethod,
                                      String paidBy, String receivedBy, String note, List<PaymentTarget> targets) {
            this(paymentId, paymentDate, amount, paymentMethod, paidBy, receivedBy, note, targets, null);
        }
    }
    public record PaymentParticipants(@NotBlank @Size(max = 80) String paidBy,
                                      @NotBlank @Size(max = 200) String receivedBy) {}
    public record SupplierPaymentDate(@jakarta.validation.constraints.NotNull LocalDate previousDate,
                                      @jakarta.validation.constraints.NotNull LocalDate date) {}
    public record SaveRequest(@NotBlank @Size(max = 200) String name, @Size(max = 40) String phone,
                              @Size(max = 400) String note, Long documentId) {}
    public record UpdateRequest(@NotBlank @Size(max = 200) String name, @Size(max = 40) String phone,
                                @Size(max = 400) String note) {}
    public record LinkRequest(@jakarta.validation.constraints.NotNull Long documentId) {}

    @GetMapping
    public ApiResponse<List<Summary>> list(
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        var args = new java.util.ArrayList<Object>();
        args.add(shops.currentId());
        StringBuilder periodFilter = new StringBuilder();
        if (shops.isDistribution() && from != null) {
            periodFilter.append(" AND d.document_date >= ?");
            args.add(SqlDialect.bindDateTime(from.atStartOfDay()));
        }
        if (shops.isDistribution() && to != null) {
            periodFilter.append(" AND d.document_date < ?");
            args.add(SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay()));
        }
        args.add(shops.currentId());
        return ApiResponse.ok(jdbc.query("""
                WITH purchases AS (
                """ + PURCHASES + periodFilter + """
                )
                SELECT s.id, s.name, s.phone, COALESCE(decimal_sum(p.total_amount), '0') AS total,
                       COALESCE(decimal_sum(p.paid), '0') AS paid,
                       COALESCE(decimal_sum(CASE WHEN decimal_compare(p.total_amount, p.paid) > 0
                           THEN decimal_subtract(p.total_amount, p.paid) ELSE '0' END), '0') AS debt
                FROM suppliers s LEFT JOIN purchases p ON p.supplier_id = s.id
                WHERE s.shop_id = ?
                GROUP BY s.id ORDER BY s.name, s.id
                """, (rs, i) -> new Summary(rs.getLong("id"), rs.getString("name"), rs.getString("phone"),
                rs.getBigDecimal("total"), rs.getBigDecimal("paid"), rs.getBigDecimal("debt")),
                args.toArray()), null);
    }

    public ApiResponse<List<Summary>> list() {
        return list(null, null);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ApiResponse<Detail> detail(@PathVariable long id) {
        return ApiResponse.ok(new Detail(requireSupplier(id), purchases(" AND d.supplier_id = ?", shops.currentId(), id),
                shops.isDistribution() ? stock.supplierPayments(id) : List.of()), null);
    }

    @PostMapping("/{id}/payments")
    public ApiResponse<StockDocumentService.SupplierPayment> pay(@PathVariable long id,
            @Valid @RequestBody SupplierPaymentRequest request) {
        return ApiResponse.ok(stock.paySupplier(id, request), "Đã ghi trả nợ nhà cung cấp");
    }

    @PutMapping("/{id}/payments/{paymentId}/participants")
    public ApiResponse<StockDocumentService.SupplierPayment> updatePaymentParticipants(@PathVariable long id,
            @PathVariable UUID paymentId, @Valid @RequestBody PaymentParticipants request) {
        return ApiResponse.ok(stock.updateSupplierPaymentParticipants(id, paymentId, request), "Đã cập nhật người trả và người thu");
    }

    @PutMapping("/{id}/payments/{paymentId}/date")
    public ApiResponse<Void> updatePaymentDate(@PathVariable long id, @PathVariable String paymentId,
            @Valid @RequestBody SupplierPaymentDate request) {
        stock.editSupplierPaymentDate(id, paymentId, request);
        return ApiResponse.ok(null, "Đã sửa ngày thực trả");
    }

    @GetMapping("/unlinked")
    public ApiResponse<List<Purchase>> unlinked() {
        return ApiResponse.ok(purchases(" AND d.supplier_id IS NULL", shops.currentId()), null);
    }

    private List<Purchase> purchases(String condition, Object... args) {
        return jdbc.query(PURCHASES + condition + " ORDER BY d.document_date DESC, d.id DESC", (rs, i) -> {
            BigDecimal total = rs.getBigDecimal("total_amount");
            BigDecimal paid = rs.getBigDecimal("paid");
            return new Purchase(rs.getLong("id"), rs.getString("document_code"), SqlDialect.readDateTime(rs, "document_date"),
                    rs.getString("counterparty_name"), total, paid, total.subtract(paid).max(BigDecimal.ZERO),
                    rs.getBigDecimal("freight_amount"), rs.getBigDecimal("quantity_kg"));
        }, args);
    }

    @PostMapping
    @Transactional
    public ApiResponse<Supplier> save(@Valid @RequestBody SaveRequest request) {
        String name = request.name().strip();
        NameValidation.requireNoLeadingDigit("Tên nhà cung cấp", name);
        jdbc.update("""
                INSERT INTO suppliers(shop_id, name, name_key, phone, note) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(shop_id, name_key) DO NOTHING
                """, shops.currentId(), name, nameKey(name), request.phone(), request.note());
        long id = findByName(jdbc, shops.currentId(), name);
        if (request.documentId() != null) linkDocument(id, request.documentId());
        audit.record(CurrentAdmin.get().id(), "SAVE_SUPPLIER", "suppliers", Long.toString(id), name);
        return ApiResponse.ok(requireSupplier(id), "Đã lưu nhà cung cấp");
    }

    @PutMapping("/{id}")
    @Transactional
    public ApiResponse<Supplier> update(@PathVariable long id, @Valid @RequestBody UpdateRequest request) {
        String name = request.name().strip();
        NameValidation.requireNoLeadingDigit("Tên nhà cung cấp", name);
        String key = nameKey(name);
        long shopId = shops.currentId();
        int updated = jdbc.update("""
                UPDATE suppliers SET name = ?, name_key = ?, phone = ?, note = ?
                WHERE id = ? AND shop_id = ? AND NOT EXISTS (
                    SELECT 1 FROM suppliers WHERE shop_id = ? AND name_key = ? AND id <> ?
                )
                """, name, key, request.phone(), request.note(), id, shopId, shopId, key, id);
        if (updated == 0) {
            requireSupplier(id);
            throw invalid("Tên nhà cung cấp đã tồn tại");
        }
        audit.record(CurrentAdmin.get().id(), "UPDATE_SUPPLIER", "suppliers", Long.toString(id), name);
        return ApiResponse.ok(requireSupplier(id), "Đã cập nhật nhà cung cấp");
    }

    @PutMapping("/{id}/documents")
    @Transactional
    public ApiResponse<Void> link(@PathVariable long id, @Valid @RequestBody LinkRequest request) {
        requireSupplier(id);
        linkDocument(id, request.documentId());
        return ApiResponse.ok(null, "Đã gắn phiếu nhập");
    }

    private void linkDocument(long supplierId, long documentId) {
        int updated = jdbc.update("""
                UPDATE stock_documents SET supplier_id = ?
                WHERE id = ? AND shop_id = ? AND document_type = 'PURCHASE' AND is_internal = 0
                  AND reversal_of_document_id IS NULL AND trashed_at IS NULL AND status IN ('DRAFT', 'CONFIRMED')
                  AND (supplier_id IS NULL OR supplier_id = ?)
                """, supplierId, documentId, shops.currentId(), supplierId);
        if (updated == 0) throw invalid("Phiếu nhập đã gắn nhà cung cấp khác hoặc không còn hiệu lực");
        audit.record(CurrentAdmin.get().id(), "LINK_SUPPLIER", "stock_documents", Long.toString(documentId),
                "Nhà cung cấp #" + supplierId);
    }

    private Supplier requireSupplier(long id) {
        return jdbc.query("SELECT id, name, phone, note FROM suppliers WHERE id = ? AND shop_id = ?",
                (rs, i) -> new Supplier(rs.getLong("id"), rs.getString("name"), rs.getString("phone"), rs.getString("note")),
                id, shops.currentId()).stream().findFirst().orElseThrow(() -> invalid("Không tìm thấy nhà cung cấp"));
    }

    static Long findByName(JdbcTemplate jdbc, long shopId, String name) {
        if (name == null || name.isBlank()) return null;
        return jdbc.queryForList("SELECT id FROM suppliers WHERE shop_id = ? AND name_key = ?",
                Long.class, shopId, nameKey(name)).stream().findFirst().orElse(null);
    }

    private static String nameKey(String name) {
        return Normalizer.normalize(name.strip(), Normalizer.Form.NFC).replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message, null);
    }
}
