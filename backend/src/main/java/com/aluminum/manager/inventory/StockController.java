package com.aluminum.manager.inventory;

import com.aluminum.manager.common.ApiResponse;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.inventory.StockDtos.DocumentDto;
import com.aluminum.manager.inventory.StockDtos.DocumentRequest;
import com.aluminum.manager.inventory.StockDtos.DocumentSummary;
import com.aluminum.manager.inventory.StockDtos.MovementDto;
import com.aluminum.manager.inventory.StockDtos.PaymentRequest;
import com.aluminum.manager.inventory.StockDtos.ReverseRequest;
import com.aluminum.manager.inventory.StockDtos.StockBalanceDto;
import com.aluminum.manager.inventory.StockDtos.InventoryCountRequest;
import com.aluminum.manager.inventory.StockDtos.InventoryCountResult;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.aluminum.manager.shop.ShopAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class StockController {

	private final StockDocumentService service;
	private final JdbcTemplate jdbc;
	private final ShopAccess shops;

	public StockController(StockDocumentService service, JdbcTemplate jdbc, ShopAccess shops) {
		this.service = service;
		this.jdbc = jdbc;
		this.shops = shops;
	}

	public record BuybackLot(long id,long categoryId,String code,String day,String supplier,java.math.BigDecimal kg,
			java.math.BigDecimal cost,java.math.BigDecimal opening,java.math.BigDecimal remaining,
			long documentId, String product, java.math.BigDecimal amount) {}
	public record OpeningKg(java.math.BigDecimal kg) {}

	@GetMapping("/stock-balances/buyback")
	public ApiResponse<List<BuybackLot>> buybackLots() {
		shops.requireManufacturing();
		return ApiResponse.ok(jdbc.query("""
				SELECT l.*, i.document_id, i.product_name_snapshot, i.line_total
				FROM buyback_lots l JOIN stock_document_items i ON i.id = l.id
				WHERE l.shop_id=? ORDER BY l.day,l.id
				""",
				(rs,n)->new BuybackLot(rs.getLong("id"),rs.getLong("category_id"),rs.getString("document_code"),rs.getString("day"),
				rs.getString("counterparty_name"),rs.getBigDecimal("quantity_base"),rs.getBigDecimal("cost"),
				rs.getBigDecimal("buyback_opening_kg"),rs.getBigDecimal("remaining"),rs.getLong("document_id"),
				rs.getString("product_name_snapshot"),rs.getBigDecimal("line_total")),shops.currentId()),null);
	}

	@PostMapping("/stock-balances/buyback/{id}/opening")
	public ApiResponse<Boolean> reconcileBuyback(@PathVariable long id,@RequestBody OpeningKg request) {
		service.reconcileBuyback(id,request.kg());
		return ApiResponse.ok(true,null);
	}

	public record DeliveredByCategory(String categoryName, java.math.BigDecimal quantityKg) {}

	@GetMapping("/stock-documents/delivered-by-category")
	public ApiResponse<List<DeliveredByCategory>> deliveredByCategory(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Long categoryId,
			@RequestParam(required = false) List<Long> customerIds) {
		StringBuilder sql = new StringBuilder("""
				SELECT c.name AS category_name, COALESCE(decimal_sum(i.quantity_base), '0') AS quantity_kg
				FROM stock_document_items i
				JOIN stock_documents d ON d.id = i.document_id
				JOIN product_categories c ON c.id = i.category_id
				WHERE d.document_type = 'SALE' AND d.status = 'CONFIRMED'
				  AND d.reversal_of_document_id IS NULL
				  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id)
				""");
		List<Object> args = new ArrayList<>();
		if (from != null) { sql.append(" AND d.document_date >= ?"); args.add(SqlDialect.bindDateTime(from.atStartOfDay())); }
		if (to != null) { sql.append(" AND d.document_date < ?"); args.add(SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay())); }
		if (categoryId != null) { sql.append(" AND i.category_id = ?"); args.add(categoryId); }
		if (customerIds != null) {
			if (customerIds.isEmpty()) return ApiResponse.ok(List.of(), null);
			sql.append(" AND d.customer_id IN (");
			for (int i = 0; i < customerIds.size(); i++) sql.append(i == 0 ? "?" : ",?");
			sql.append(")");
			args.addAll(customerIds);
		}
		sql.append(shops.shopOnly("d"));
		sql.append(" GROUP BY c.name ORDER BY c.name");
		return ApiResponse.ok(jdbc.query(sql.toString(), (rs, rowNum) ->
				new DeliveredByCategory(rs.getString("category_name"), rs.getBigDecimal("quantity_kg")), args.toArray()), null);
	}

	@GetMapping("/stock-documents")
	public ApiResponse<List<DocumentSummary>> list(
			@RequestParam(required = false) String type,
			@RequestParam(required = false) String filter,
			@RequestParam(required = false) String status,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) String purchaseSource,
			@RequestParam(defaultValue = "false") boolean completeRange) {
		String bucket = filter != null && !filter.isBlank() ? filter : status;
		return ApiResponse.ok(service.list(type, bucket, from, to, q, purchaseSource, completeRange), null);
	}

	@PostMapping("/stock-documents/{id}/trash")
	public ApiResponse<DocumentDto> trash(@PathVariable long id) {
		return ApiResponse.ok(service.moveToTrash(id), "Đã chuyển vào thùng rác");
	}

	@PostMapping("/stock-documents/{id}/restore")
	public ApiResponse<DocumentDto> restore(@PathVariable long id) {
		return ApiResponse.ok(service.restoreFromTrash(id), "Đã khôi phục phiếu");
	}

	@GetMapping("/stock-documents/{id}")
	public ApiResponse<DocumentDto> get(@PathVariable long id, @RequestParam(defaultValue = "false") boolean internalHistory,
			@RequestParam(defaultValue = "false") boolean supplierHistory) {
		if (supplierHistory) return ApiResponse.ok(service.getSupplierPurchaseHistory(id), null);
		return ApiResponse.ok(internalHistory ? service.getInternalPurchaseHistory(id) : service.getForView(id), null);
	}

	@PostMapping("/stock-documents/common-aluminum")
	public ApiResponse<String> ensureCommonAluminum() {
		return ApiResponse.ok(service.ensureCommonAluminum(), null);
	}

	public record MonthlyDocumentsRequest(@jakarta.validation.constraints.NotEmpty @jakarta.validation.constraints.Size(max = 500) java.util.List<@jakarta.validation.constraints.NotNull @Valid DocumentRequest> documents) {}

	@PostMapping("/stock-documents/monthly-sales")
	public ApiResponse<java.util.List<DocumentDto>> createMonthlySales(@Valid @RequestBody MonthlyDocumentsRequest request) {
		return ApiResponse.ok(service.createMonthlySales(request.documents()), "Đã lưu các phiếu bán trong tháng");
	}

	@PostMapping("/stock-documents/sales/workshop-draft-batch")
	public ApiResponse<List<DocumentDto>> createWorkshopSaleDrafts(@Valid @RequestBody MonthlyDocumentsRequest request) {
		return ApiResponse.ok(service.createWorkshopSaleDrafts(request.documents()), "Đã tạo các phiếu bán nháp");
	}

	@PostMapping("/stock-documents/monthly-purchases")
	public ApiResponse<List<DocumentDto>> createMonthlyPurchases(@Valid @RequestBody MonthlyDocumentsRequest request) {
		return ApiResponse.ok(service.createMonthlyPurchases(request.documents()), "Đã lưu các phiếu nhập trong tháng");
	}

	@PostMapping("/stock-documents")
	public ApiResponse<DocumentDto> create(@Valid @RequestBody DocumentRequest request, @RequestParam(defaultValue = "false") boolean confirm) {
		if (confirm) return ApiResponse.ok(service.saveAndConfirm(null, request), "Đã xác nhận phiếu");
		return ApiResponse.ok(service.createDraft(request), "Đã lưu phiếu nháp");
	}

	@PutMapping("/stock-documents/{id}")
	public ApiResponse<DocumentDto> update(@PathVariable long id, @Valid @RequestBody DocumentRequest request, @RequestParam(defaultValue = "false") boolean confirm) {
		if (confirm) return ApiResponse.ok(service.saveAndConfirm(id, request), "Đã xác nhận phiếu");
		return ApiResponse.ok(service.updateDraft(id, request), "Đã lưu phiếu nháp");
	}

	@PostMapping("/stock-documents/{id}/cancel")
	public ApiResponse<DocumentDto> cancel(@PathVariable long id) {
		return ApiResponse.ok(service.cancelDraft(id), "Đã hủy phiếu nháp");
	}

	public record ConfirmDraftsRequest(
			@jakarta.validation.constraints.NotEmpty @jakarta.validation.constraints.Size(max = 500)
			List<@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Positive Long> ids) {}

	@PostMapping("/stock-documents/sales/confirm-batch")
	public ApiResponse<Integer> confirmSales(@Valid @RequestBody ConfirmDraftsRequest request) {
		return ApiResponse.ok(service.confirmSales(request.ids()), "Đã xác nhận các phiếu bán");
	}

	@PostMapping("/stock-documents/purchases/confirm-batch")
	public ApiResponse<Integer> confirmPurchases(@Valid @RequestBody ConfirmDraftsRequest request) {
		return ApiResponse.ok(service.confirmPurchases(request.ids()), "Đã xác nhận các phiếu nhập");
	}

	@PostMapping("/stock-documents/{id}/confirm")
	public ApiResponse<DocumentDto> confirm(@PathVariable long id) {
		return ApiResponse.ok(service.confirm(id), "Đã xác nhận phiếu");
	}

	@PostMapping("/stock-documents/{id}/reverse")
	public ApiResponse<DocumentDto> reverse(@PathVariable long id, @Valid @RequestBody ReverseRequest request) {
		return ApiResponse.ok(service.reverse(id, request.reason()), "Đã đảo phiếu");
	}

	@PostMapping("/stock-documents/{id}/payments")
	public ApiResponse<DocumentDto> pay(@PathVariable long id, @Valid @RequestBody PaymentRequest request) {
		return ApiResponse.ok(service.addPayment(id, request), "Đã ghi thanh toán");
	}

	@PostMapping("/stock-documents/payments/batch")
	public ApiResponse<List<StockDtos.BatchCollectionItem>> collectBatch(
			@Valid @RequestBody StockDtos.BatchCollectionRequest request) {
		return ApiResponse.ok(service.collectBatch(request), "Đã ghi thu các hóa đơn đã chọn");
	}

	public record MultipleCustomerPayments(
			@jakarta.validation.constraints.NotEmpty @jakarta.validation.constraints.Size(max = 30)
			java.util.List<StockDtos.@jakarta.validation.constraints.NotNull @Valid BatchCollectionRequest> payments) {}

	@PostMapping("/stock-documents/payments/multiple")
	public ApiResponse<List<List<StockDtos.BatchCollectionItem>>> collectMultiple(
			@Valid @RequestBody MultipleCustomerPayments request) {
		return ApiResponse.ok(service.collectMultiple(request.payments()), "Đã ghi nhận các lần thu");
	}

	public record PaymentDateRequest(@jakarta.validation.constraints.NotNull LocalDate date) {}

	public record CustomerPaymentDateRequest(@jakarta.validation.constraints.NotNull LocalDate previousDate,
			@jakarta.validation.constraints.NotNull LocalDate date) {}

	@PutMapping("/stock-documents/customer-payments/{customerId}/{paymentId}/date")
	public ApiResponse<Void> editCustomerPaymentDate(@PathVariable long customerId, @PathVariable long paymentId,
			@Valid @RequestBody CustomerPaymentDateRequest request) {
		service.editCustomerPaymentDate(customerId, paymentId, request.previousDate(), request.date());
		return ApiResponse.ok(null, "Đã sửa ngày thực nhận");
	}

	@PutMapping("/stock-documents/customer-payments/{customerId}/{paymentId}")
	public ApiResponse<Void> editCustomerPayment(@PathVariable long customerId, @PathVariable long paymentId,
			@Valid @RequestBody StockDtos.CustomerPaymentEdit request) {
		service.editCustomerPayment(customerId, paymentId, request);
		return ApiResponse.ok(null, "Đã sửa phiếu thu");
	}

	@PostMapping("/stock-documents/customer-payments/{customerId}/{paymentId}/void")
	public ApiResponse<Void> voidCustomerPayment(@PathVariable long customerId, @PathVariable long paymentId,
			@RequestParam LocalDate previousDate) {
		service.voidCustomerPayment(customerId, paymentId, previousDate);
		return ApiResponse.ok(null, "Đã hủy lần thu");
	}

	@PutMapping("/stock-documents/{id}/payments/{paymentId}/date")
	public ApiResponse<DocumentDto> editPaymentDate(@PathVariable long id, @PathVariable long paymentId,
			@Valid @RequestBody PaymentDateRequest request) {
		return ApiResponse.ok(service.editPaymentDate(id, paymentId, request.date()), "Đã sửa ngày thanh toán");
	}

	@PutMapping("/stock-documents/{id}/confirmed")
	public ApiResponse<DocumentDto> editConfirmed(@PathVariable long id, @Valid @RequestBody DocumentRequest request) {
		return ApiResponse.ok(service.editConfirmed(id, request), "Đã sửa phiếu");
	}

	@GetMapping("/stock-balances")
	public ApiResponse<List<StockBalanceDto>> balances(
			@RequestParam(required = false) String q,
			@RequestParam(defaultValue = "false") boolean onlyInStock) {
		return ApiResponse.ok(service.balances(q, onlyInStock), null);
	}

	@PostMapping("/stock-balances/count")
	public ApiResponse<InventoryCountResult> count(@Valid @RequestBody InventoryCountRequest request) {
		return ApiResponse.ok(service.applyPhysicalCount(request.items(), request.countDate()), "Đã lưu kiểm kê và điều chỉnh tồn kho");
	}

	@GetMapping("/stock-movements")
	public ApiResponse<List<MovementDto>> movements(@RequestParam long productId,
			@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
		return ApiResponse.ok(service.movements(productId, from, to), null);
	}
}
