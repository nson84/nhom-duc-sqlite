import type { AnnualBook } from "./annual-book-api";
import { expenseLabelFromDescription, formatExpenseNote } from "../finance/expense-kinds";

const money = (value: number | null | undefined) => value == null ? "—" : new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 0 }).format(value) + " đ";
const qty = (value: number | null | undefined) => value == null ? "—" : new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 3 }).format(value);
const tonnes = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 6 });
const kilograms = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 6 });
const date = (value: string) => day(value.slice(0, 10));
const day = (value: string) => new Date(`${value}T00:00:00`).toLocaleDateString("vi-VN");
const paymentDay = (value: string) => value.slice(0, 10).split("-").reverse().join("/");
const esc = (value: string | number | null | undefined) => String(value ?? "").replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
})[char] ?? char);
const sum = (values: number[]) => values.reduce((total, value) => total + Number(value), 0);
const row = (values: (string | number)[], cells = "td") => `<tr>${values.map((value) => `<${cells}>${value}</${cells}>`).join("")}</tr>`;
const table = (headers: string[], rows: string[][], empty = "Không có dữ liệu", className?: string) => `<table${className ? ` class="${className}"` : ""}><thead>${row(headers.map(esc), "th")}</thead><tbody>${rows.length ? rows.map((cells) => row(cells)).join("") : `<tr><td colspan="${headers.length}">${empty}</td></tr>`}</tbody></table>`;
const categoryNames: Record<string, string> = {
  SALE_RECEIPT: "Thu tiền bán hàng", OTHER_INCOME: "Thu khác / bán phế liệu",
  PURCHASE_PAYMENT: "Trả tiền nhập hàng", PAYROLL: "Chi công thợ",
  OPERATING_EXPENSE: "Chi phí hoạt động / ăn uống", MAINTENANCE: "Bảo trì",
  OTHER_EXPENSE: "Chi khác",
};

function saleBlock(book: AnnualBook, sale: AnnualBook["sales"][number]) {
  const distribution = book.shopCode === "DISTRIBUTION";
  const showCategory = book.shopCode !== "MANUFACTURING";
  const workshopAccount = book.shopCode === "MANUFACTURING" && sale.customerId != null;
  const items = book.saleItems.filter((item) => item.documentId === sale.id);
  const payments = book.payments.filter((payment) => payment.documentId === sale.id);
  const paymentRows = payments.map((payment) => {
    const method = ({ CASH: "Tiền mặt", TRANSFER: "Chuyển khoản", OTHER: "Khác" } as Record<string, string>)[payment.method] ?? payment.method;
    return [
      esc(distribution ? paymentDay(payment.date) : date(payment.date)),
      money(payment.amount),
      method ? `<span class="payment-method">${esc(method)}</span>` : "",
    ];
  });
  const remaining = Math.max(0, sale.total - sale.paidNow - (sale.discountNow ?? 0));
  const paid = remaining <= 0;
  return `<div class="invoice ${workshopAccount ? "" : paid ? "invoice-paid" : "invoice-unpaid"}">
    <div class="invoice-heading"><h4>${esc(sale.code)} · ${esc(date(sale.date))}</h4>${workshopAccount ? "" : `<span class="payment-status ${paid ? "status-paid" : "status-unpaid"}">${paid ? "✓ Đã thanh toán" : sale.paidNow > 0 ? "⚠ Thanh toán một phần" : "⚠ Chưa thanh toán"}</span>`}</div>
    ${table(["Sản phẩm", ...(showCategory ? ["Loại nhôm"] : []), "Số lượng", "Đơn giá", "Thành tiền"], items.map((item) => [
      esc(item.product), ...(showCategory ? [esc(item.category)] : []), `${qty(item.quantity)} ${esc(item.unit)}`, money(item.unitPrice), money(item.amount),
    ]))}
    ${!workshopAccount ? `<p><strong>Đã trả: ${money(sale.paidNow)}</strong>${sale.discountNow ? ` · Giảm nợ: ${money(sale.discountNow)}` : ""}</p>` : payments.length ? "<p><strong>Khoản thu gắn trực tiếp với phiếu</strong></p>" : ""}
    ${!paymentRows.length ? "" : distribution
      ? table(["Ngày thanh toán", "Số tiền", "Hình thức"], paymentRows, undefined, "invoice-payment-table")
      : `<ul class="invoice-payments">${paymentRows.map(([day, amount, method]) =>
        `<li>${day} · ${amount}${method ? ` ${method}` : ""}</li>`).join("")}</ul>`}
    ${!workshopAccount ? `<p><strong>Còn nợ: ${money(remaining)}</strong></p>` : ""}
    ${!workshopAccount && (sale.paidNow !== sale.paidAsOf || sale.discountNow !== sale.discountAsOf) ? `<p class="period-note">Tại ngày chốt ${day(book.periodTo)}: đã trả ${money(sale.paidAsOf)}, còn nợ ${money(Math.max(0, sale.total - sale.paidAsOf - (sale.discountAsOf ?? 0)))}.</p>` : ""}
  </div>`;
}

function transactions(book: AnnualBook, kind: "receipts" | "expenses") {
  const entries = book[kind];
  const groupOf = (entry: typeof entries[number]) => kind === "expenses"
    ? expenseLabelFromDescription(entry.description) ?? entry.category : entry.category;
  const groups = [...new Set(entries.map(groupOf))];
  return `<section class="chapter"><h2>${kind === "receipts" ? "Sổ thu" : "Sổ chi"} · ${esc(book.shopName)}</h2>
    <p>Ghi theo ngày thu/chi thực tế từ ${day(book.periodFrom)} đến ${day(book.periodTo)}. Tiền thu nợ cũ hoặc trả nợ cũ không tính lãi lần hai.</p>
    ${groups.map((category) => {
      const rows = entries.filter((entry) => groupOf(entry) === category);
      return `<h3>${esc(categoryNames[category] ?? category)} · ${money(sum(rows.map((entry) => entry.amount)))}</h3>`
        + table(["Ngày / tháng", "Mã", kind === "expenses" ? "Người trả" : "Người thu", "Nội dung", "Số tiền"], rows.map((entry) => {
          let description = formatExpenseNote(entry.description);
          let person = entry.spentBy ?? "";
          let receiver = "";
          if (kind === "receipts" || entry.category === "PURCHASE_PAYMENT") {
            const noteIndex = description.indexOf(". Ghi chú:");
            let details = noteIndex < 0 ? description : description.slice(0, noteIndex);
            const collector = /\. Người thu:\s*(.+)$/u.exec(details);
            if (collector) {
              receiver = collector[1].trim();
              details = details.slice(0, collector.index);
            }
            if (kind === "expenses") {
              const payer = /\. Người trả:\s*(.+)$/u.exec(details);
              person = entry.receiptPayer?.trim() || payer?.[1].trim() || person;
              if (payer) details = details.slice(0, payer.index);
            } else {
              person = entry.receiptReceiver?.trim() || receiver || person;
            }
            description = details + (noteIndex < 0 ? "" : description.slice(noteIndex));
          }
          return [
            esc(entry.monthlySummary ? `Tổng tháng ${entry.date.slice(5, 7)}/${entry.date.slice(0, 4)}` : day(entry.date.slice(0, 10))),
            esc(entry.code), esc(person || "—"), esc(description), money(entry.amount),
          ];
        }), undefined, kind === "receipts" ? "receipt-table" : "expense-table");
    }).join("") || "<p>Không có giao dịch.</p>"}
    <p class="grand">Tổng ${kind === "receipts" ? "thu" : "chi"}: ${money(sum(entries.map((entry) => entry.amount)))}</p>
  </section>`;
}

function workshopSupplierTables(book: AnnualBook, purchases: AnnualBook["purchases"]) {
  const groups = new Map<string, { name: string; purchases: AnnualBook["purchases"] }>();
  const supplierKey = (name: string) => name.normalize("NFC").trim().replace(/\s+/g, " ").toLocaleLowerCase("vi");
  const linkedSuppliers = new Map<string, number>();
  for (const purchase of purchases) {
    if (purchase.supplierId != null && purchase.supplierName) {
      linkedSuppliers.set(supplierKey(purchase.supplierName), purchase.supplierId);
    }
  }
  const itemsByPurchase = new Map<number, AnnualBook["purchaseItems"]>();
  for (const item of book.purchaseItems) {
    const items = itemsByPurchase.get(item.documentId) ?? [];
    items.push(item);
    itemsByPurchase.set(item.documentId, items);
  }
  for (const purchase of purchases) {
    const name = purchase.supplierName?.trim() || purchase.supplier?.trim() || "Chưa ghi nhà cung cấp";
    const supplierId = purchase.supplierId ?? linkedSuppliers.get(supplierKey(name));
    const key = supplierId == null ? `name:${supplierKey(name)}` : `id:${supplierId}`;
    const group = groups.get(key) ?? { name, purchases: [] };
    if (purchase.supplierName) group.name = purchase.supplierName;
    group.purchases.push(purchase);
    groups.set(key, group);
  }
  const headers = ["Số phiếu", "Ngày nhập", "Sản phẩm", "Khối lượng (kg)", "Đơn giá (đ/kg)", "Thành tiền"];
  return [...groups.values()].sort((a, b) => a.name.localeCompare(b.name, "vi")).map(({ name, purchases }) => {
    const sorted = [...purchases].sort((a, b) => a.date.localeCompare(b.date) || a.id - b.id);
    const periodPurchases = sorted.filter(purchase => purchase.date.slice(0, 10) >= book.periodFrom);
    const previousPurchases = sorted.filter(purchase => purchase.date.slice(0, 10) < book.periodFrom);
    const rows = (entries: AnnualBook["purchases"]) => entries.map(purchase => {
      const sign = [esc(purchase.code), esc(paymentDay(purchase.date))];
      const items = itemsByPurchase.get(purchase.id) ?? [];
      if (!items.length) return row([...sign, "Chưa có dòng sản phẩm", "—", "—", money(purchase.total)]);
      const adjustment = Math.round(Number(purchase.total) - sum(items.map(item => item.amount)));
      return items.map(item => {
        const price = Number(item.quantityKg) > 0 ? Number(item.amount) / Number(item.quantityKg) : null;
        return row([...sign, esc(item.product), kilograms.format(item.quantityKg),
          `${price != null && !Number.isInteger(price) ? "≈ " : ""}${money(price)}`, money(item.amount)]);
      }).join("")
        + (adjustment ? row([...sign, "Điều chỉnh tiền phiếu", "—", "—", money(adjustment)]) : "");
    }).join("");
    const periodKg = sum(periodPurchases.flatMap(purchase => (itemsByPurchase.get(purchase.id) ?? []).map(item => item.quantityKg)));
    const paid = sum(sorted.map(purchase => purchase.paidAsOf));
    const debt = sum(sorted.map(purchase => Math.max(0, purchase.total - purchase.paidAsOf)));
    const totals = [
      ["Tiền hàng trong kỳ", money(sum(periodPurchases.map(purchase => purchase.total)))],
      ...(previousPurchases.length ? [["Tiền phiếu trước kỳ", money(sum(previousPurchases.map(purchase => purchase.total)))]] : []),
      ["Đã trả / giảm / bù trừ", money(paid)],
      ["Còn nợ nhà cung cấp", money(debt)],
    ];
    return `<h3 class="supplier-heading">${esc(name)}</h3>
      <table class="supplier-purchase-table"><thead>${row(headers.map(esc), "th")}</thead><tbody>
        ${rows(periodPurchases)}
        ${previousPurchases.length ? `<tr><th colspan="6">Phiếu trước kỳ có liên quan</th></tr>${rows(previousPurchases)}` : ""}
        <tr class="supplier-total"><th scope="row" colspan="3">Tổng kết nhà cung cấp</th>
          <td><strong>${kilograms.format(periodKg)} kg</strong><br>Trong kỳ</td>
          <td colspan="2">${totals.map(([label, value]) => `<div class="supplier-amount"><span>${label}</span><strong>${value}</strong></div>`).join("")}</td></tr>
      </tbody></table>`;
  }).join("");
}

function shopHtml(book: AnnualBook) {
  // Printed order must remain stable even if an API caller supplies unsorted invoices.
  book = { ...book, sales: [...book.sales].sort((a, b) => b.date.localeCompare(a.date) || b.id - a.id) };
  const customerSales = book.sales.filter((sale) => sale.customerId != null);
  const currentDebt = (sale: AnnualBook["sales"][number]) => Math.max(0, sale.total - sale.paidNow - (sale.discountNow ?? 0));
  const debtors = customerSales.filter((sale) => currentDebt(sale) > 0);
  const openSalesByCustomer = new Map<number, AnnualBook["sales"]>();
  for (const sale of debtors) {
    if (sale.customerId == null) continue;
    const sales = openSalesByCustomer.get(sale.customerId) ?? [];
    sales.push(sale);
    openSalesByCustomer.set(sale.customerId, sales);
  }
  const workshop = book.shopCode === "MANUFACTURING";
  const workshopBalance = (customer: AnnualBook["customers"][number]) => customer.currentDebt ?? customer.closingDebt;
  const workshopReceipts = (customer: AnnualBook["customers"][number]) => customer.receivedNow ?? customer.receipts;
  const showWorkshopBalance = (value: number) => value < 0 ? `Trả trước ${money(-value)}` : money(value);
  const totalBookSales = workshop ? sum(book.customers.map(c => c.sales)) : sum(customerSales.map(sale => sale.total));
  const totalCollected = workshop ? sum(book.customers.map(workshopReceipts)) : sum(customerSales.map(sale => sale.paidNow));
  const totalCurrentDebt = workshop
    ? sum(book.customers.map(c => Math.max(0, workshopBalance(c)))) : sum(debtors.map(currentDebt));
  const totalClosingDebt = workshop
    ? sum(book.customers.map(c => Math.max(0, c.closingDebt))) : sum(book.customers.map(c => c.closingDebt));
  const soldInPeriod = (sale: AnnualBook["sales"][number]) => sale.date.slice(0, 10) >= book.periodFrom;
  const externalPurchases = book.purchases.filter((purchase) => !purchase.internal);
  const customerAnchor = (id: number) => `customer-${book.shopCode}-${id}`;
  return `<section class="shop-cover"><h1>${esc(book.shopName)}</h1><h2>Sổ tổng hợp ${esc(book.periodName)}</h2>
    <p>Kỳ từ ${day(book.periodFrom)} đến hết ngày ${day(book.periodTo)}</p>
    <p>Trạng thái: <strong>${book.closed ? "Đã chốt kỳ" : "Chưa có bản chốt kỳ - số liệu tạm tính"}</strong></p>
    <div class="summary"><div>Nợ khách tại ngày chốt <b>${money(totalClosingDebt)}</b></div>
      <div>Khách còn nợ đến lúc in <b>${money(totalCurrentDebt)}</b></div>
      <div>Phiếu chưa gắn khách còn nợ đến lúc in <b>${money(sum(book.sales.filter((s) => s.customerId == null).map(currentDebt)))}</b></div>
      <div>Tồn nhôm <b>${qty(sum(book.stock.map((s) => s.quantityKg)))} kg</b></div>
      <div>Giá trị tồn đã chốt <b>${money(book.inventoryValue)}</b></div>
      <div>Còn nợ nhà cung cấp tại ngày chốt <b>${money(sum(externalPurchases.map((p) => Math.max(0, p.total - p.paidAsOf))))}</b></div>
      <div>Lãi đã chốt <b>${money(book.profit)}</b></div></div>
    <h3>Nội dung</h3><ol><li>Tổng hợp khách mua</li><li>${workshop ? "Tổng kết và các khoản trả của từng khách" : "Mỗi khách một mục chi tiết phiếu bán"}</li>
      <li>Khách còn nợ đến lúc in</li><li>Sổ thu</li><li>Sổ chi</li><li>Phiếu nhập và nợ nhà cung cấp</li>${workshop ? "<li>Công thợ theo tháng</li>" : "<li>Xuất nhôm nội bộ sang Xưởng</li>"}<li>Tồn kho cuối kỳ</li></ol>
  </section>
  <section class="chapter"><h2>Tổng hợp khách mua · ${esc(book.shopName)}</h2>
    ${table(["Khách hàng", "Khối lượng đã lấy", "Tiền hàng trong sổ", workshop ? "Đã thu từ đầu kỳ đến lúc in" : "Đã trả đến lúc in", "Còn nợ hiện tại"],
      book.customers.map((c) => {
        const sales = customerSales.filter(sale => sale.customerId === c.id && (!workshop || soldInPeriod(sale)));
        return [
          esc(c.name), `${qty(sum(book.saleItems.filter(item => sales.some(sale => sale.id === item.documentId)).map(item => item.quantityKg)))} kg`,
          money(workshop ? c.sales : sum(sales.map(sale => sale.total))),
          money(workshop ? workshopReceipts(c) : sum(sales.map(sale => sale.paidNow))),
          workshop ? showWorkshopBalance(workshopBalance(c)) : money(sum(sales.map(currentDebt))),
        ];
      }))}
    <p class="grand">Tổng tiền các phiếu: ${money(totalBookSales)} · Đã thu đến lúc in: ${money(totalCollected)} · Còn nợ hiện tại: ${money(totalCurrentDebt)}</p>
    <p class="period-note">Nợ tại ngày chốt ${day(book.periodTo)}: ${money(totalClosingDebt)}. ${workshop ? "Số hiện tại theo sổ khách và tính cả phát sinh sau kỳ." : "Số hiện tại có thể khác do khách trả sau kỳ."}</p>
  </section>
  ${workshop ? '<section class="chapter"><h2>Tổng kết từng khách hàng</h2>' : ""}
  ${book.customers.map((customer) => {
      const sales = book.sales.filter((sale) => sale.customerId === customer.id);
      const items = book.saleItems.filter(item => sales.some(sale => sale.id === item.documentId && (!workshop || soldInPeriod(sale))));
      const kilogramsByCategory = new Map<string, number>();
      for (const item of items) {
        const category = item.category || "Chưa rõ loại";
        kilogramsByCategory.set(category, (kilogramsByCategory.get(category) ?? 0) + Number(item.quantityKg));
      }
      const showCategoryWeights = kilogramsByCategory.size > 1 || !kilogramsByCategory.has("Nhôm chung");
      const weightSummary = [
        `<strong>${tonnes.format(sum(items.map(item => item.quantityKg)) / 1000)} tấn</strong>`,
        ...(showCategoryWeights
          ? Array.from(kilogramsByCategory, ([category, kg]) => `${esc(category)}: ${tonnes.format(kg / 1000)} tấn`)
          : []),
      ].join("<br>");
      if (workshop) {
        const payments = customer.payments?.map(payment =>
          `<div class="customer-payment">${paymentDay(payment.date)} · ${money(payment.amount)}</div>`).join("") || "—";
        return `<section class="workshop-customer-summary" id="${customerAnchor(customer.id)}">
          <h4>Tổng kết khách hàng ${esc(customer.name)}</h4>
          ${table(["Tổng khối lượng nhôm", "Tổng tiền các phiếu", "Đã thu từ đầu kỳ đến lúc in", "Khoản trả theo ngày", "Tổng còn nợ"], [[
            weightSummary, money(customer.sales), money(workshopReceipts(customer)), payments, showWorkshopBalance(workshopBalance(customer)),
          ]])}
          <p class="period-note">Số dư tại ngày chốt ${day(book.periodTo)} · ${showWorkshopBalance(customer.closingDebt)}</p>
        </section>`;
      }
      return `<section class="chapter customer-page" id="${customerAnchor(customer.id)}"><h2>Khách hàng: ${esc(customer.name)}</h2>
        <p>Điện thoại: ${esc(customer.phone || "—")} · Ghi chú: ${esc(customer.note || "—")}</p>
        ${sales.length ? sales.map((sale) => saleBlock(book, sale)).join("") : "<p>Không có phiếu bán còn liên quan trong kỳ.</p>"}
        <h4>Tổng kết khách hàng ${esc(customer.name)}</h4>
        ${table(["Tổng khối lượng nhôm", "Tổng tiền các phiếu", workshop ? "Đã thu từ đầu kỳ đến lúc in" : "Tổng tiền đã trả", "Tổng còn nợ"], [[
          weightSummary, money(workshop ? customer.sales : sum(sales.map(sale => sale.total))),
          money(workshop ? workshopReceipts(customer) : sum(sales.map(sale => sale.paidNow))),
          workshop ? showWorkshopBalance(workshopBalance(customer)) : money(sum(sales.map(currentDebt))),
        ]])}
        ${workshop ? `<p class="period-note">Số dư tại ngày chốt ${day(book.periodTo)} · ${showWorkshopBalance(customer.closingDebt)}</p>` : ""}
      </section>`;
    }).join("")}
  ${workshop ? "</section>" : ""}
    ${book.sales.filter((sale) => sale.customerId == null).length ? `<section class="chapter customer-page"><h2>Phiếu bán chưa gắn khách</h2>${book.sales.filter((sale) => sale.customerId == null).map((sale) => saleBlock(book, sale)).join("")}</section>` : ""}
  <section class="chapter"><h2>Khách còn nợ đến lúc in · ${esc(book.shopName)}</h2>
    ${workshop ? table(["Khách", "Điện thoại", "Còn nợ tại ngày chốt", "Còn nợ đến lúc in"],
      book.customers.filter(customer => workshopBalance(customer) > 0).map(customer => [
        esc(customer.name), esc(customer.phone), showWorkshopBalance(customer.closingDebt), money(workshopBalance(customer)),
      ])) : table(["Khách", "Tiền các phiếu còn nợ", "Đã thu trên các phiếu", "Còn nợ"], Array.from(openSalesByCustomer, ([customerId, sales]) => {
      const customer = book.customers.find((c) => c.id === customerId);
      return [esc(customer?.name || sales[0].customerName), money(sum(sales.map(sale => sale.total))),
        money(sum(sales.map(sale => sale.paidNow))), money(sum(sales.map(currentDebt)))];
    }), "Không có khách còn nợ", "customer-debt-summary")}
    <p class="grand">Tổng nợ khách đã gắn hiện tại: ${money(totalCurrentDebt)}</p>
    ${book.sales.filter((s) => s.customerId == null && currentDebt(s) > 0).length
      ? `<h3>Phiếu còn nợ chưa gắn khách</h3>${table(["Tên ghi trên phiếu", "Phiếu", "Ngày bán", "Còn nợ"],
        book.sales.filter((s) => s.customerId == null && currentDebt(s) > 0).map((s) => [
          esc(s.customerName || "—"), esc(s.code), esc(date(s.date)), money(currentDebt(s)),
        ]))}` : ""}
  </section>
  ${transactions(book, "receipts")}${transactions(book, "expenses")}
  <section class="chapter"><h2>Phiếu nhập và nợ nhà cung cấp · ${esc(book.shopName)}</h2>
    <p>${workshop ? `Tổng khối lượng và tiền hàng tính theo phiếu nhập trong kỳ. Công nợ tính đến hết ngày ${day(book.periodTo)}, gồm cả phiếu trước kỳ có liên quan.`
      : "Gồm phiếu nhập trong kỳ, phiếu cũ còn nợ cuối kỳ và phiếu cũ có trả tiền trong kỳ. Tiền trả thực tế cũng nằm trong Sổ chi."}</p>
    ${(workshop ? workshopSupplierTables(book, externalPurchases) : externalPurchases.map((purchase) => `<div class="invoice"><h3>${esc(purchase.code)} · ${esc(date(purchase.date))}</h3>
      <p>Nhà cung cấp: ${esc(purchase.supplier || "—")}${purchase.notes ? ` · Ghi chú: ${esc(purchase.notes)}` : ""}</p>
      ${table(["Sản phẩm", "Loại nhôm", "Số lượng", "Đơn giá", "Thành tiền"],
        book.purchaseItems.filter((item) => item.documentId === purchase.id).map((item) => [
          esc(item.product), esc(item.category), `${qty(item.quantity)} ${esc(item.unit)}`, money(item.unitPrice), money(item.amount),
        ]))}
      <p class="total">Tiền phiếu: ${money(purchase.total)} · Đã trả và giảm đến ${day(book.periodTo)}: ${money(purchase.paidAsOf)} · Còn nợ: ${money(Math.max(0, purchase.total - purchase.paidAsOf))}</p>
    </div>`).join("")) || "<p>Không có phiếu nhập nhà cung cấp liên quan.</p>"}
    <p class="grand">Tổng nợ nhà cung cấp từ phiếu: ${money(sum(externalPurchases.map((p) => Math.max(0, p.total - p.paidAsOf))))}</p>
  </section>
  ${workshop ? `<section class="chapter"><h2>Công thợ theo tháng · ${esc(book.shopName)}</h2>
    <p>Mỗi tháng ghi riêng từng nhân viên. Tiền đã chi thực tế nằm trong Sổ chi; không cộng hai bảng thành một khoản chi.</p>
    ${[...new Set(book.wages.map((w) => `${w.year}-${String(w.month).padStart(2, "0")}`))].map((month) => `<h3>Tháng ${esc(month.slice(5))}/${esc(month.slice(0, 4))}</h3>
      ${book.wages.filter((w) => `${w.year}-${String(w.month).padStart(2, "0")}` === month).map((w) => {
        const events = book.wageEvents.filter((event) => event.year === w.year && event.month === w.month && event.employeeId === w.employeeId);
        return `<div class="invoice"><h4>${esc(w.employee)}</h4>
          ${table(["Khoản", "Số tiền / số ngày", "Ghi chú"], [
            ["Ngày công", qty(w.days), ""], ["Lương cơ bản", money(w.basePay), ""], ["Tăng ca", money(w.overtimePay), "Đã duyệt"],
            ["Thưởng cộng vào lương", money(w.bonusPay), "Gồm thưởng công và thưởng lễ chưa nhận"],
            ["Phụ cấp", money(w.allowances), ""], ["Khấu trừ", money(w.deductions), ""],
            ["Đã ứng trong tháng", money(w.advanceAmount), w.advanceAmount > sum(events.filter(event => event.kind === "Ứng lương").map(event => event.amount)) ? "Có phần ứng cũ chưa ghi ngày" : ""],
            ["Tiền công còn lĩnh", money(w.totalPay), "Đã trừ tiền ứng"],
          ])}
          ${events.length ? table(["Ngày", "Khoản", "Số tiền", "Trạng thái / ghi chú"], events.map((event) => [
            day(event.date), esc(event.kind), money(event.amount),
            `${event.kind === "Ứng lương" ? "Đã ứng, đã trừ vào thực lĩnh" : event.kind.startsWith("Thưởng lễ") ? event.received ? "Đã nhận trực tiếp; không cộng vào lương" : "Chưa nhận; đã cộng vào lương" : "Đã cộng vào lương"}${event.note ? ` · ${esc(event.note)}` : ""}`,
          ])) : ""}
        </div>`;
      }).join("")}`).join("") || "<p>Chưa có kỳ công nhân viên trong khoảng này.</p>"}
  </section>` : `<section class="chapter"><h2>Xuất nhôm nội bộ sang Xưởng · ${esc(book.shopName)}</h2>
    <p>Các phiếu chuyển nội bộ trong kỳ chỉ để đối chiếu khối lượng và giá chuyển; không cộng vào doanh thu, tiền thu hoặc công nợ khách.</p>
    ${book.transfersOut.map((transfer) => `<div class="invoice"><h3>${esc(transfer.code)} · ${esc(date(transfer.date))} · Nội bộ</h3>
      ${table(["Sản phẩm", "Loại nhôm", "Số lượng", "Giá chuyển / đơn vị", "Thành tiền"],
        book.transferItems.filter((item) => item.documentId === transfer.id).map((item) => [
          esc(item.product), esc(item.category), `${qty(item.quantity)} ${esc(item.unit)}`, money(item.unitPrice), money(item.amount),
        ]))}
      <p class="total">Tổng khối lượng: ${qty(sum(book.transferItems.filter((item) => item.documentId === transfer.id).map((item) => item.quantityKg)))} kg · Giá trị chuyển: ${money(transfer.total)}</p>
    </div>`).join("") || "<p>Không có phiếu xuất nội bộ trong kỳ.</p>"}
    <p class="grand">Tổng nhôm xuất nội bộ trong kỳ: ${qty(sum(book.transferItems.map((item) => item.quantityKg)))} kg · ${money(sum(book.transfersOut.map((transfer) => transfer.total)))}</p>
  </section>`}
  <section class="chapter"><h2>Tồn kho cuối kỳ · ${esc(book.shopName)}</h2>
    <p>Khối lượng theo mốc ${day(book.periodTo)}. Xưởng lấy số kiểm kê kỳ; Phân phối lấy biến động kho đến cuối kỳ.</p>
    ${table(["Sản phẩm / nhóm", "Loại nhôm", "Số lượng (kg)", "Giá trị kiểm kê"], book.stock.map((s) => [
      esc(s.product), esc(s.category), qty(s.quantityKg), money(s.value),
    ]))}
    <p class="grand">Tổng khối lượng: ${qty(sum(book.stock.map((s) => s.quantityKg)))} kg · Giá trị tồn đã chốt: ${money(book.inventoryValue)}</p>
  </section>`;
}

export function buildAnnualBookHtml(books: AnnualBook[]) {
  return `<!doctype html><html lang="vi"><head><meta charset="utf-8"><title>Sổ cuối kỳ ${esc(books[0]?.periodName ?? "")}</title>
  <style>
    @page { size: A4; margin: 16mm 13mm 17mm; @bottom-center { content: counter(page); font-size: 9pt; color: #666; } }
    * { box-sizing: border-box; } body { font: 10pt Arial, sans-serif; color: #192533; line-height: 1.35; margin: 0; }
    h1 { font-size: 25pt; margin: 0 0 8mm; } h2 { font-size: 16pt; border-bottom: 1.5pt solid #183b63; padding-bottom: 3mm; margin: 0 0 6mm; }
    h3 { font-size: 12pt; margin: 7mm 0 3mm; } h4 { font-size: 10pt; margin: 4mm 0 2mm; }
    p { margin: 2mm 0; } table { width: 100%; border-collapse: collapse; margin: 3mm 0 5mm; font-size: 8.5pt; }
    th, td { border: 0.5pt solid #aab6c1; padding: 1.8mm 2mm; text-align: left; vertical-align: top; overflow-wrap: anywhere; }
    th { background: #e8eef4; } thead { display: table-header-group; } tr, .invoice { break-inside: avoid; }
    .receipt-table, .expense-table { table-layout: fixed; }
    :is(.receipt-table, .expense-table) th:nth-child(1) { width: 12%; }
    :is(.receipt-table, .expense-table) th:nth-child(2) { width: 17%; }
    :is(.receipt-table, .expense-table) th:nth-child(3) { width: 14%; }
    :is(.receipt-table, .expense-table) th:last-child { width: 20%; text-align: center; }
    :is(.receipt-table, .expense-table) td:last-child { text-align: center; white-space: nowrap; overflow-wrap: normal; font-variant-numeric: tabular-nums; }
    .shop-cover { break-before: page; min-height: 230mm; padding-top: 25mm; }
    .shop-cover:first-child { break-before: auto; } .chapter { break-before: page; }
    .distribution-book { display: contents; }
    .distribution-book:not(:first-child) > .shop-cover { break-before: page; }
    .distribution-book :is(th, td) { text-align: center; vertical-align: middle; }
    .customer-page { break-before: page; } .customer-page > h2 { margin-top: 0; }
    .customer-page > table:last-child { break-inside: avoid; }
    .workshop-customer-summary h4 { break-after: avoid; }
    .customer-payment + .customer-payment { margin-top: 1mm; }
    a { color: #183b63; text-decoration: none; }
    .invoice { border: 1pt solid #c8d2dc; border-radius: 2mm; padding: 3mm; margin: 5mm 0; }
    .invoice-heading { display: flex; justify-content: space-between; align-items: center; gap: 4mm; }
    .invoice-heading h4 { margin: 0 0 2mm; }
    .invoice-paid { border-left: 3pt solid #198754; }
    .invoice-unpaid { border: 1.2pt solid #c83c3c; border-left: 3pt solid #c83c3c; background: #fff4f2; }
    .payment-status { font-weight: bold; padding: 1.5mm 2mm; border-radius: 1mm; white-space: nowrap; }
    .invoice-payments { margin: 1mm 0 2mm; padding-inline-start: 5mm; }
    .invoice-payments li { margin-block: 1mm; }
    .invoice-payment-table { table-layout: fixed; font-variant-numeric: tabular-nums; }
    .invoice-payment-table :is(th, td):nth-child(2) { white-space: nowrap; }
    .customer-debt-summary :is(th, td):not(:first-child) { font-variant-numeric: tabular-nums; white-space: nowrap; }
    .supplier-heading { break-after: avoid; }
    .supplier-purchase-table :is(th, td) { text-align: center; vertical-align: middle; }
    .supplier-purchase-table td:nth-child(2), .supplier-purchase-table td:nth-child(n+4) { white-space: nowrap; font-variant-numeric: tabular-nums; }
    .supplier-total td { background: #e8eef4; }
    .supplier-amount { display: flex; justify-content: space-between; gap: 2mm; text-align: left; }
    .supplier-amount strong { text-align: right; white-space: nowrap; }
    .payment-method { display: inline-block; padding: 0.3mm 1.5mm; border: 0.5pt solid #aab6c1; border-radius: 1mm; font-size: 8pt; }
    .status-paid { color: #166534; background: #dcfce7; }
    .status-unpaid { color: #991b1b; background: #fee2e2; }
    .period-note { color: #4b5563; font-size: 8.5pt; }
    .summary { display: grid; grid-template-columns: 1fr 1fr; gap: 5mm; margin: 15mm 0; }
    .summary div { border: 1px solid #9fb0c2; padding: 5mm; } .summary b { display: block; margin-top: 2mm; }
    .total, .grand { text-align: right; font-weight: bold; } .grand { border-top: 1px solid #8c9dae; padding-top: 3mm; }
    @media screen { body { background: #dce3e9; padding: 15mm; } .shop-cover, .chapter { background: white; padding: 15mm; margin: 0 auto 12mm; width: 210mm; max-width: 100%; box-shadow: 0 2mm 10mm #0002; } }
  </style></head><body>${books.map(book => book.shopCode === "DISTRIBUTION"
    ? `<div class="distribution-book">${shopHtml(book)}</div>`
    : shopHtml(book)).join("")}</body></html>`;
}
