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

export async function listSuppliers() {
  return (await api.get<Envelope<SupplierSummary[]>>("/api/v1/suppliers")).data.data;
}

export async function getSupplier(id: string) {
  return (await api.get<Envelope<{ supplier: Supplier; purchases: SupplierPurchase[] }>>("/api/v1/suppliers/" + id)).data.data;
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
