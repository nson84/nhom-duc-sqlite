import { api } from "../../services/api-client";

type Envelope<T> = { data: T };

export type Supplier = { id: number; name: string; phone?: string; note?: string };
export type SupplierSummary = Supplier & { total: number; paid: number; debt: number };
export type SupplierPurchase = {
  id: number;
  documentCode: string;
  documentDate: string;
  supplierOnDocument?: string;
  total: number;
  paid: number;
  debt: number;
  freight: number;
  quantityKg: number;
};

export type SupplierPayment = {
  id: string;
  paymentDate: string;
  amount: number;
  paymentMethod?: string;
  note?: string;
  discountAmount: number;
  allocations: { documentId: number; documentCode: string; amount: number; discountAmount: number }[];
};

export async function listSuppliers(period?: { from: string; to: string }) {
  return (await api.get<Envelope<SupplierSummary[]>>("/api/v1/suppliers", { params: period })).data.data;
}

export async function getSupplier(id: string) {
  return (await api.get<Envelope<{ supplier: Supplier; purchases: SupplierPurchase[]; payments: SupplierPayment[] }>>("/api/v1/suppliers/" + id)).data.data;
}

export async function paySupplier(supplierId: number, input: {
  paymentId: string;
  paymentDate: string;
  amount: number;
  discountAmount: number;
  paymentMethod: "TRANSFER" | "CASH";
  paidBy: string;
  receivedBy: string;
  note?: string;
  targets: { documentId: number; debt: number }[];
}) {
  return (await api.post<Envelope<SupplierPayment>>(`/api/v1/suppliers/${supplierId}/payments`, input)).data.data;
}

export async function updateSupplierPaymentParticipants(supplierId: number, paymentId: string, input: { paidBy: string; receivedBy: string }) {
  return (await api.put<Envelope<SupplierPayment>>(
    `/api/v1/suppliers/${supplierId}/payments/${paymentId}/participants`, input,
  )).data.data;
}

export async function updateSupplierPaymentDate(supplierId: number, paymentId: string, previousDate: string, date: string) {
  await api.put(`/api/v1/suppliers/${supplierId}/payments/${encodeURIComponent(paymentId)}/date`, { previousDate, date }, {
    params: { workingYear: null, workingMonth: null },
  });
}

export async function saveSupplier(values: { name: string; phone?: string; note?: string; documentId?: number }) {
  return (await api.post<Envelope<Supplier>>("/api/v1/suppliers", values)).data.data;
}

export async function updateSupplier(id: number, values: { name: string; phone?: string; note?: string }) {
  return (await api.put<Envelope<Supplier>>("/api/v1/suppliers/" + id, values)).data.data;
}

export async function listUnlinkedPurchases() {
  return (await api.get<Envelope<SupplierPurchase[]>>("/api/v1/suppliers/unlinked")).data.data;
}

export async function linkSupplierPurchase(supplierId: number, documentId: number) {
  await api.put("/api/v1/suppliers/" + supplierId + "/documents", { documentId });
}
