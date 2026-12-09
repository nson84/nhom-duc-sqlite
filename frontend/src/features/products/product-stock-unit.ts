import type { Category, Product, ProductUnit } from "./products-api";

/** Đơn vị tồn kho mặc định — theo kg; bán lẻ thường theo tạ (100 kg). */
export const DEFAULT_STOCK_UNIT = "kg";

export const RETAIL_UNIT_TA = "tạ";

export const KG_PER_TA = 100;

export const KG_PER_TON = 1000;

export type PurchaseWeightUnit = "kg" | "tạ" | "tấn";

export function activeUnits(product: Product): ProductUnit[] {
  return product.units.filter((u) => u.active);
}

export function kgUnit(product: Product): ProductUnit | undefined {
  return product.units.find((u) => u.active && u.base) ?? product.units.find((u) => u.active && u.unitName === DEFAULT_STOCK_UNIT);
}

export function tonUnit(product: Product): ProductUnit | undefined {
  return product.units.find((u) => u.active && u.unitName === "tấn");
}

export function taUnit(product: Product): ProductUnit | undefined {
  return product.units.find((u) => u.active && u.unitName === RETAIL_UNIT_TA);
}

export function weightFactor(unit: PurchaseWeightUnit): number {
  if (unit === "tấn") return KG_PER_TON;
  if (unit === "tạ") return KG_PER_TA;
  return 1;
}

export function purchaseUnit(product: Product, weightUnit: PurchaseWeightUnit): ProductUnit | undefined {
  return weightUnit === "tấn" ? tonUnit(product) : kgUnit(product);
}

export const kgQuantityFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 6 });

export function formatTonFromKg(kg: number): string {
  if (!Number.isFinite(kg) || kg <= 0) return "—";
  const tons = kg / KG_PER_TON;
  return Number.isInteger(tons) ? String(tons) : tons.toLocaleString("vi-VN", { maximumFractionDigits: 3 });
}

function roundToThousand(value: number): number {
  if (!Number.isFinite(value) || value <= 0) return 0;
  return Math.round(value / 1000) * 1000;
}

/** Giá bán gợi ý theo kg / tạ / tấn từ loại nhôm (ưu tiên giá riêng từng đơn vị nếu có). */
export function suggestSalePricePerWeightUnit(
  category: Category | undefined | null,
  unit: PurchaseWeightUnit,
): number {
  if (!category) return 0;
  const perKg = Number(category.defaultSellingPrice) || 0;
  if (unit === "tấn") {
    return roundToThousand(Number(category.defaultSellingPriceTon) || Math.round(perKg * KG_PER_TON));
  }
  if (unit === "tạ") {
    return roundToThousand(Number(category.defaultSellingPriceTa) || Math.round(perKg * KG_PER_TA));
  }
  return roundToThousand(perKg);
}

/** Gợi ý đơn giá bán theo đơn vị khối lượng của dòng từ loại nhôm. */
export function suggestSalePricePerUnit(category: Category | undefined | null, unit: ProductUnit): number {
  if (unit.unitName === "tấn") return suggestSalePricePerWeightUnit(category, "tấn");
  if (unit.unitName === RETAIL_UNIT_TA) return suggestSalePricePerWeightUnit(category, "tạ");
  return suggestSalePricePerWeightUnit(category, "kg");
}
