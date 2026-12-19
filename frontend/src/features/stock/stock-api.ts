import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";

export type BuybackLot = { id:number; categoryId:number; code:string; day:string; supplier:string|null; kg:number; cost:number; opening:number|null; remaining:number|null;
  documentId: number; product: string; amount: number };
export async function listBuybackLots() {
  return (await api.get<Envelope<BuybackLot[]>>("/api/v1/stock-balances/buyback")).data.data;
}
export async function reconcileBuyback(id:number, kg:number) {
  await api.post("/api/v1/stock-balances/buyback/"+id+"/opening",{kg});
}

type Envelope<T> = { success: boolean; data: T; message?: string };

export type DocumentType = "PURCHASE" | "SALE" | "ADJUSTMENT_IN" | "ADJUSTMENT_OUT";

export type PricingBasis = "LINE" | "KG" | "TA" | "TON";

export type DocumentItem = {
  id: number;
  productId: number;
  categoryId: number | null;
  categoryName?: string | null;
  unitId: number | null;
  productCode: string;
  productName: string;
  unitName: string;
  billingUnit?: string | null;
  pricingBasis?: PricingBasis | null;
  widthM?: number | null;
  heightM?: number | null;
  /** Khi bán m²: khối lượng trừ tồn (kg) = quantityBase. */
  quantityDocument: number;
  factorToBase: number;
  quantityBase: number;
  unitPrice: number;
  lineDiscount: number;
  lineNote?: string | null;
  buyback?: boolean;
  buybackLotId?: number | null;
  buybackKg?: number | null;
  materialKg?: number | null;
  lineTotal: number;
  costPerBase: number | null;
  costTotal: number | null;
  /** Giá vốn theo bảng giá nhập chuẩn đúng ngày phiếu; null khi chưa có lịch sử giá. */
  purchasePriceId?: number | null;
  standardCostPerBase?: number | null;
  standardCostTotal?: number | null;
  factoryPurchaseItemId?: number | null;
  factoryReferenceCostPerKg?: number | null;
  enteredCostPerKg?: number | null;
};

export type Payment = {
  customerDiscountAmount?: number;
  supplierDiscountAmount?: number;
  supplierPaymentTotal?: number | null;
  id: number;
  paymentDate: string;
  amount: number;
  paymentMethod: string | null;
  note: string | null;
  /** Tài khoản ghi thu. Trống với lần thu cũ không ghép được nhật ký. */
  collectedBy?: string | null;
};

export type StockDocument = {
  id: number;
  freightAmount?: number;
  supplierId?: number | null;
  documentCode: string;
  documentType: DocumentType;
  status: "DRAFT" | "CONFIRMED" | "CANCELLED";
  documentDate: string;
  counterpartyName: string | null;
  customerId?: number | null;
  issuedBy: string | null;
  receivedBy: string | null;
  reason: string | null;
  subtotal: number;
  discountAmount: number;
  totalAmount: number;
  paidAmount: number;
  offsetAmount?: number;
  paymentStatus: "UNPAID" | "PARTIAL" | "PAID";
  paymentMethod: string | null;
  reversalOfDocumentId: number | null;
  reversedByDocumentId: number | null;
  confirmedAt: string | null;
  notes: string | null;
  paperSource?: boolean;
  items: DocumentItem[];
  payments: Payment[];
  internal?: boolean;
  internalPairDocumentId?: number | null;
  internalPairDocumentCode?: string | null;
  trashedAt?: string | null;
};

export type DocumentSummary = {
  buyback?: boolean;
  id: number;
  documentCode: string;
  documentType: DocumentType;
  status: StockDocument["status"];
  documentDate: string;
  counterpartyName: string | null;
  customerId?: number | null;
  totalAmount: number;
  quantityKg?: number;
  paymentStatus: StockDocument["paymentStatus"];
  internal?: boolean;
  internalPairDocumentId?: number | null;
  internalPairDocumentCode?: string | null;
  trashedAt?: string | null;
};

/** Bộ lọc danh sách phiếu bán / nhập. */
export type DocumentListFilter = "all" | "unpaid" | "partial" | "paid" | "draft" | "voided" | "trash" | "internal-history";

export type DocumentInput = {
  freightAmount?: number;
  documentType: "PURCHASE" | "SALE";
  documentDate: string;
  counterpartyName?: string;
  customerId?: number | null;
  issuedBy?: string;
  receivedBy?: string;
  reason?: string;
  discountAmount: number;
  paymentMethod?: string;
  notes?: string;
  idempotencyKey?: string;
  paperSource?: boolean;
  items: {
    enteredCostPerKg?: number;
    productId: number;
    categoryId: number;
    unitId: number;
    quantityDocument: number;
    unitPrice: number;
    lineDiscount: number;
  lineNote?: string | null;
  buyback?: boolean;
  buybackLotId?: number | null;
  buybackKg?: number | null;
  materialKg?: number | null;
    billingUnit?: string;
    pricingBasis?: PricingBasis;
    widthM?: number;
    heightM?: number;
    /** Bắt buộc khi billingUnit = m2 — kg trừ tồn. */
    stockQuantityKg?: number;
    factoryPurchaseItemId?: number;
  }[];
};

export type StockBalance = {
  productId: number;
  productCode: string;
  productName: string;
  categoryId: number;
  categoryName: string;
  baseUnitName: string;
  quantityBase: number;
  averageCostPerBase: number;
  stockValue: number;
  purchasedKg: number;
  purchasedValue: number;
  deliveredKg: number;
  latestCountScrapKg: number;
  latestCountLossKg: number;
};

export type InventoryCountResult = {
  adjustedItems: number;
  shortageKg: number;
  surplusKg: number;
  documentCodes: string[];
};

export type Movement = {
  id: number;
  movementAt: string;
  documentCode: string;
  internal: boolean;
  movementType: "IN" | "OUT";
  quantityDeltaBase: number;
  unitCost: number;
};

export async function listDocuments(params: {
  type?: string;
  filter?: DocumentListFilter | string;
  purchaseSource?: "customer" | "standard";
  status?: string;
  q?: string;
  from?: string;
  to?: string;
  completeRange?: boolean;
}) {
  return (await api.get<Envelope<DocumentSummary[]>>("/api/v1/stock-documents", { params })).data.data;
}

export async function trashDocument(id: number) {
  return (await api.post<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/trash`)).data.data;
}

export async function restoreDocument(id: number) {
  return (await api.post<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/restore`)).data.data;
}

export async function getDocument(id: number, internalHistory = false, supplierHistory = false) {
  return (await api.get<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}`, { params: supplierHistory ? { supplierHistory } : internalHistory ? { internalHistory } : undefined })).data.data;
}

export async function loadDocumentsForPrint(rows: readonly { id: number }[], signal?: AbortSignal) {
  const documents: StockDocument[] = [];
  for (const row of rows) {
    signal?.throwIfAborted();
    try {
      documents.push(await getDocument(row.id));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status === 401) await api.get("/api/v1/auth/me");
      else if (failure.code !== "DATABASE_BUSY") throw error;
      signal?.throwIfAborted();
      documents.push(await getDocument(row.id));
    }
  }
  return documents;
}

export async function getCarryoverDocument(id: number) {
  return (await api.get<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}`, {
    params: { workingYear: null, workingMonth: null },
  })).data.data;
}

export async function ensureCommonAluminum() {
  return (await api.post<Envelope<string>>("/api/v1/stock-documents/common-aluminum")).data.data;
}

export async function saveMonthlyPurchases(documents: DocumentInput[]) {
  return (await api.post<Envelope<StockDocument[]>>("/api/v1/stock-documents/monthly-purchases", { documents })).data.data;
}

export async function saveMonthlySales(documents: DocumentInput[]) {
  return (await api.post<Envelope<StockDocument[]>>("/api/v1/stock-documents/monthly-sales", { documents })).data.data;
}

export async function saveWorkshopSaleDrafts(documents: DocumentInput[]) {
  return (await api.post<Envelope<StockDocument[]>>("/api/v1/stock-documents/sales/workshop-draft-batch", { documents })).data.data;
}

export async function saveDocument(id: number | undefined, input: DocumentInput, confirm = false) {
  const response = id
    ? await api.put<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}`, input, { params: { confirm } })
    : await api.post<Envelope<StockDocument>>("/api/v1/stock-documents", input, { params: { confirm } });
  return response.data.data;
}

export async function editConfirmedDocument(id: number, input: DocumentInput) {
  return (await api.put<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/confirmed`, input)).data.data;
}

export async function confirmSales(ids: number[]): Promise<number> {
  return (await api.post<Envelope<number>>("/api/v1/stock-documents/sales/confirm-batch", { ids })).data.data;
}

export async function confirmPurchases(ids: number[]): Promise<number> {
  return (await api.post<Envelope<number>>("/api/v1/stock-documents/purchases/confirm-batch", { ids })).data.data;
}

export async function documentAction(id: number, action: "confirm" | "cancel") {
  return (await api.post<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/${action}`)).data.data;
}

export async function reverseDocument(id: number, reason: string) {
  return (await api.post<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/reverse`, { reason })).data.data;
}

export async function addPayment(
  id: number,
  input: {
    amount: number;
    paymentMethod: string;
    paymentDate?: string;
    note?: string;
    idempotencyKey: string;
    collectedBy?: string;
    paidBy?: string;
    confirmLockedCarryoverMonth?: boolean;
  },
  period?: { workingYear: number | null; workingMonth: string },
) {
  return (await api.post<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/payments`, input, { params: period })).data.data;
}

export type BatchCollectionItem = { documentId: number; documentCode: string; documentDate: string; amount: number; discountAmount?: number };

type CustomerCollectionInput = {
  customerId: number;
  paymentDate: string;
  paymentMethod: string;
  collectedBy: string;
  receiptId: string;
  paidBy?: string;
  note?: string;
  advanceAmount?: number;
  invoices: { documentId: number; amount: number; expectedDebt?: number; discountAmount?: number }[];
};

export async function collectCustomerPayments(payments: CustomerCollectionInput[], workingYear: number) {
  return (await api.post<Envelope<BatchCollectionItem[][]>>("/api/v1/stock-documents/payments/multiple", { payments }, {
    params: { workingYear, workingMonth: null },
  })).data.data;
}

export async function editPaymentDate(id: number, paymentId: number, date: string) {
  return (await api.put<Envelope<StockDocument>>(`/api/v1/stock-documents/${id}/payments/${paymentId}/date`, { date })).data.data;
}

export async function editCustomerPaymentDate(customerId: number, paymentId: string, previousDate: string, date: string) {
  await api.put(`/api/v1/stock-documents/customer-payments/${customerId}/${paymentId}/date`, { previousDate, date }, {
    params: { workingYear: null, workingMonth: null },
  });
}

export async function editCustomerPayment(
  customerId: number, paymentId: string,
  input: { previousDate: string; date: string; method: string; payer?: string; receiver?: string; note?: string; amount?: number },
) {
  await api.put("/api/v1/stock-documents/customer-payments/" + customerId + "/" + paymentId, input, {
    params: { workingYear: null, workingMonth: null },
  });
}

export async function voidCustomerPayment(customerId: number, paymentId: string, previousDate: string) {
  await api.post(`/api/v1/stock-documents/customer-payments/${customerId}/${paymentId}/void`, null, {
    params: { previousDate, workingYear: null, workingMonth: null },
  });
}

export async function listBalances(params: { q?: string; onlyInStock?: boolean }) {
  return (await api.get<Envelope<StockBalance[]>>("/api/v1/stock-balances", { params })).data.data;
}

export type DeliveredByCategoryRow = { categoryName: string; quantityKg: number };

export async function getDeliveredByCategory(params: { from?: string; to?: string; customerIds?: number[]; categoryId?: number; scope?: "all" }) {
  return (await api.get<Envelope<DeliveredByCategoryRow[]>>("/api/v1/stock-documents/delivered-by-category", { params: {
    from: params.from, to: params.to, customerIds: params.customerIds?.join(","), categoryId: params.categoryId, scope: params.scope,
  } })).data.data;
}

export async function listMovements(productId: number, from: string, to: string) {
  return (await api.get<Envelope<Movement[]>>("/api/v1/stock-movements", { params: { productId, from, to } })).data.data;
}
